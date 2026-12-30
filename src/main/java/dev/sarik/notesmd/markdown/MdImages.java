package dev.sarik.notesmd.markdown;

import java.awt.AWTError;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Iterator;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import javax.imageio.ImageIO;

import dev.sarik.notesmd.NotesMd;
import dev.sarik.notesmd.config.NotesConfig;
import com.mojang.blaze3d.platform.NativeImage;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;

/**
 * Asynchronous image loader and LRU DynamicTexture cache for Markdown images.
 * 1. Reads bytes on Util.ioPool()
 * 2. Validates dimensions via ImageIO ImageReader before decoding the raster
 * 3. Downscales to NotesConfig.maxImageSize and converts to NativeImage
 * 4. Uploads DynamicTexture + TextureManager.register on the render thread
 * 5. Enforces an LRU byte budget (NotesConfig.imageCacheMB) with a short grace window
 *    and retains decoded dimensions so evicted images reload without layout thrashing
 */
public final class MdImages {

	public static final MdImages INSTANCE = new MdImages();

	public enum State {
		LOADING,
		READY,
		FAILED
	}

	public record ImageEntry(Identifier textureId, int width, int height, long bytes, State state) {
	}

	private static final AtomicInteger NEXT_ID = new AtomicInteger(0);
	private static final int MAX_KNOWN_DIMENSIONS = 512;
	private static final long EVICT_GRACE_NANOS = 2_000_000_000L;

	// Render-thread only LRU map (accessOrder = true)
	private final LinkedHashMap<Path, ImageEntry> cache = new LinkedHashMap<>(32, 0.75f, true);
	private final LinkedHashMap<Path, int[]> knownDimensions = new LinkedHashMap<>(64, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<Path, int[]> eldest) {
			return size() > MAX_KNOWN_DIMENSIONS;
		}
	};
	private final Map<Path, Long> loadedAtNanos = new HashMap<>();
	private final Set<Path> inFlight = ConcurrentHashMap.newKeySet();
	private final ConcurrentHashMap<Path, AtomicLong> pathEpochs = new ConcurrentHashMap<>();
	private long totalCachedBytes = 0L;
	private volatile Runnable onImageLoadedCallback;
	private final AtomicLong loadGeneration = new AtomicLong(0L);
	private final AtomicLong cacheEpoch = new AtomicLong(0L);
	private volatile boolean shuttingDown = false;

	private MdImages() {
	}

	public void setOnImageLoadedCallback(Runnable callback) {
		this.onImageLoadedCallback = callback;
	}

	/** Monotonic counter bumped whenever an image finishes loading (READY or FAILED). */
	public long getLoadGeneration() {
		return loadGeneration.get();
	}

	private void markLoadFinished() {
		loadGeneration.incrementAndGet();
		Runnable cb = this.onImageLoadedCallback;
		if (cb != null) {
			cb.run();
		}
	}

	/**
	 * Returns the current cached state for the given image path, kicking off an async load if needed.
	 * Must be called on the client render thread.
	 */
	public ImageEntry getOrRequest(Path imagePath) {
		if (imagePath == null) {
			return null;
		}
		shuttingDown = false;
		Path key = imagePath.toAbsolutePath().normalize();
		ImageEntry entry = cache.get(key);
		if (entry != null) {
			return entry;
		}

		if (inFlight.add(key)) {
			final long epoch = cacheEpoch.get();
			final AtomicLong keyEpoch = pathEpochs.computeIfAbsent(key, ignored -> new AtomicLong());
			final long requestedKeyEpoch = keyEpoch.get();
			final int maxDim = Math.max(16, Math.min(NotesConfig.maxImageSize, (int)Math.sqrt((long)Math.max(1, NotesConfig.imageCacheMB) * 1024L * 1024L / 4L)));
			CompletableFuture.supplyAsync(() -> decodeImage(key, maxDim), Util.ioPool())
					.whenComplete((decoded, err) -> {
						Minecraft mc = Minecraft.getInstance();
						if (mc == null) {
							if (decoded != null) decoded.close();
							inFlight.remove(key);
							return;
						}
						mc.execute(() -> {
							boolean current = !shuttingDown && epoch == cacheEpoch.get() && keyEpoch.get() == requestedKeyEpoch && inFlight.contains(key);
							if (!current) {
								if (keyEpoch.get() == requestedKeyEpoch) inFlight.remove(key);
								if (decoded != null) decoded.close();
								return;
							}
							inFlight.remove(key);
							if (err != null || decoded == null) {
								if (decoded != null) decoded.close();
								cache.put(key, new ImageEntry(null, 0, 0, 0, State.FAILED));
								markLoadFinished();
								return;
							}
							boolean dimensionsChanged = registerTextureOnRenderThread(key, decoded);
							if (dimensionsChanged) {
								markLoadFinished();
							}
						});
					});
		}

		int[] dims = knownDimensions.get(key);
		return new ImageEntry(null, dims != null ? dims[0] : 0, dims != null ? dims[1] : 0, 0, State.LOADING);
	}

	/** Evicts a single image path (e.g. when modified/deleted on disk by NotesWatcher). */
	public void evict(Path imagePath) {
		if (imagePath == null) {
			return;
		}
		Path key = imagePath.toAbsolutePath().normalize();
		pathEpochs.computeIfAbsent(key, ignored -> new AtomicLong()).incrementAndGet();
		inFlight.remove(key);
		knownDimensions.remove(key);
		loadedAtNanos.remove(key);
		removeCachedOnly(key);
	}

	private void removeCachedOnly(Path key) {
		ImageEntry removed = cache.remove(key);
		if (removed != null) {
			totalCachedBytes = Math.max(0L, totalCachedBytes - removed.bytes());
			if (removed.textureId() != null) {
				releaseTexture(removed.textureId());
			}
		}
	}

	/** Releases all cached textures (called on screen removed() or CLIENT_STOPPING). */
	public void evictAll() {
		cacheEpoch.incrementAndGet();
		inFlight.clear();
		loadedAtNanos.clear();
		for (ImageEntry entry : cache.values()) if (entry.textureId() != null) releaseTexture(entry.textureId());
		cache.clear();
		totalCachedBytes = 0L;
	}

	public void trimToBudget() {
		evictOverBudget(null, true);
	}

	public void clearOnImageLoadedCallback() {
		onImageLoadedCallback = null;
	}

	public void releaseAll() {
		shuttingDown = true;
		cacheEpoch.incrementAndGet();
		inFlight.clear();
		pathEpochs.clear();
		knownDimensions.clear();
		loadedAtNanos.clear();
		for (ImageEntry entry : cache.values()) {
			if (entry.textureId() != null) {
				releaseTexture(entry.textureId());
			}
		}
		cache.clear();
		totalCachedBytes = 0L;
	}

	private boolean registerTextureOnRenderThread(Path key, NativeImage nativeImage) {
		// Replace any stale cached texture without bumping pathEpochs or dropping known dimensions
		removeCachedOnly(key);
		loadedAtNanos.remove(key);

		int w = nativeImage.getWidth();
		int h = nativeImage.getHeight();
		int[] prev = knownDimensions.get(key);
		boolean dimensionsChanged = prev == null || prev[0] != w || prev[1] != h;
		long bytes = (long) w * (long) h * 4L;
		Identifier id = Identifier.fromNamespaceAndPath(NotesMd.MOD_ID, "md_img_" + NEXT_ID.incrementAndGet());

		try {
			DynamicTexture tex = new DynamicTexture(() -> id.toString(), nativeImage);
			Minecraft.getInstance().getTextureManager().register(id, tex);
			cache.put(key, new ImageEntry(id, w, h, bytes, State.READY));
			knownDimensions.put(key, new int[] { w, h });
			loadedAtNanos.put(key, System.nanoTime());
			totalCachedBytes += bytes;
			evictOverBudget(key, false);
			return dimensionsChanged;
		} catch (Exception e) {
			nativeImage.close();
			NotesMd.LOGGER.warn("Failed to upload dynamic texture for {}: {}", key, e.getMessage());
			cache.put(key, new ImageEntry(null, 0, 0, 0, State.FAILED));
			return true;
		}
	}

	private void evictOverBudget(Path keepKey, boolean ignoreGrace) {
		long budget = (long) Math.max(1, NotesConfig.imageCacheMB) * 1024L * 1024L;
		long now = System.nanoTime();
		Iterator<Map.Entry<Path, ImageEntry>> it = cache.entrySet().iterator();
		while (totalCachedBytes > budget && cache.size() > 1 && it.hasNext()) {
			Map.Entry<Path, ImageEntry> eldest = it.next();
			Path eldestKey = eldest.getKey();
			if (keepKey != null && eldestKey.equals(keepKey)) continue;
			if (!ignoreGrace) {
				Long loadedAt = loadedAtNanos.get(eldestKey);
				if (loadedAt != null && now - loadedAt < EVICT_GRACE_NANOS) {
					continue;
				}
			}
			ImageEntry entry = eldest.getValue();
			it.remove();
			loadedAtNanos.remove(eldestKey);
			totalCachedBytes = Math.max(0L, totalCachedBytes - entry.bytes());
			if (entry.textureId() != null) {
				releaseTexture(entry.textureId());
			}
		}
	}

	private static void releaseTexture(Identifier id) {
		try {
			Minecraft mc = Minecraft.getInstance();
			if (mc != null && mc.getTextureManager() != null) {
				mc.getTextureManager().release(id);
			}
		} catch (Exception ignored) {
		}
	}

	private static NativeImage decodeImage(Path path, int maxDim) {
		try {
			if (!Files.isRegularFile(path)) {
				return null;
			}
			long size = Files.size(path);
			// Safety cap: don't decode giant >32 MB images into heap
			if (size <= 0 || size > 32L * 1024L * 1024L) {
				return null;
			}
			byte[] data = Files.readAllBytes(path);

			// Validate dimensions before allocating the full raster.
			System.setProperty("java.awt.headless", "true");
			try (ImageInputStream stream = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
				if (stream == null) return null;
				Iterator<ImageReader> readers = ImageIO.getImageReaders(stream);
				if (!readers.hasNext()) return null;
				ImageReader reader = readers.next();
				try { reader.setInput(stream, true, true); int w = reader.getWidth(0), h = reader.getHeight(0);
					if (w <= 0 || h <= 0 || w > 16384 || h > 16384 || (long)w * h > 64_000_000L) return null;
					BufferedImage buffered = reader.read(0);
					return buffered == null ? null : bufferedToNativeImage(buffered, maxDim);
				} finally { reader.dispose(); }
			}
		} catch (IOException | RuntimeException | AWTError e) {
			NotesMd.LOGGER.debug("Failed to decode image {}: {}", path, e.getMessage());
			return null;
		}
	}

	private static NativeImage bufferedToNativeImage(BufferedImage src, int maxDim) {
		int sw = src.getWidth();
		int sh = src.getHeight();
		int dw = sw;
		int dh = sh;
		if (sw > maxDim || sh > maxDim) {
			double scale = Math.min((double) maxDim / sw, (double) maxDim / sh);
			dw = Math.max(1, (int) Math.round(sw * scale));
			dh = Math.max(1, (int) Math.round(sh * scale));
		}

		BufferedImage argb = new BufferedImage(dw, dh, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = argb.createGraphics();
		try {
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			g.drawImage(src, 0, 0, dw, dh, null);
		} finally {
			g.dispose();
		}

		NativeImage img = new NativeImage(dw, dh, false);
		for (int y = 0; y < dh; y++) {
			for (int x = 0; x < dw; x++) {
				img.setPixel(x, y, argb.getRGB(x, y));
			}
		}
		return img;
	}

}
