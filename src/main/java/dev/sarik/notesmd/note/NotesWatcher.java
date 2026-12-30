package dev.sarik.notesmd.note;

import java.io.IOException;
import java.nio.file.ClosedWatchServiceException;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;

import dev.sarik.notesmd.util.StoragePaths;

/**
 * Pure-Java daemon file watcher with 200 ms per-path coalescing,
 * self-write suppression, recursive vault and attachments registration (skipping dot-dirs),
 * overflow detection, and 2 s fallback polling when WatchService registration fails.
 */
public class NotesWatcher {

	public static final int MAX_WATCH_DEPTH = 16;
	public static final long DEFAULT_DEBOUNCE_MS = 200L;
	private static final long SELF_WRITE_TTL_NANOS = TimeUnit.SECONDS.toNanos(5);
	private static final long FALLBACK_POLL_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(2);

	public enum EventKind {
		CREATE,
		MODIFY,
		DELETE
	}

	public record FileChange(Path path, EventKind kind, boolean isConfig) {
	}

	public record DrainResult(List<FileChange> changes, boolean overflowed) {
		public boolean isEmpty() {
			return changes.isEmpty() && !overflowed;
		}
	}

	private record PendingEvent(EventKind kind, long lastEventNanos, boolean isConfig) {
	}

	private record SelfWriteRecord(long mtimeMillis, long size, long recordedNanos) {
	}

	private final long debounceNanos;
	private final Consumer<String> warnLogger;
	private final ConcurrentHashMap<Path, PendingEvent> pending = new ConcurrentHashMap<>();
	private final ConcurrentHashMap<Path, SelfWriteRecord> selfWrites = new ConcurrentHashMap<>();
	private final AtomicBoolean overflowFlag = new AtomicBoolean(false);
	private final AtomicBoolean running = new AtomicBoolean(false);

	private final Object watchLock = new Object();
	private WatchService watchService;
	private Thread watcherThread;
	private final Map<WatchKey, Path> keyToDir = new HashMap<>();
	private final Map<Path, WatchKey> dirToKey = new HashMap<>();

	private volatile Path globalRoot;
	private volatile boolean recursiveGlobal;
	private volatile Path scopeRoot;
	private volatile Path attachmentsRoot;
	private volatile Path configFile;
	private volatile Path configDir;

	private volatile boolean fallbackPolling;
	private volatile boolean loggedFallbackWarning;
	private long lastFallbackPollNanos;
	private final Map<Path, Long> lastPolledMtime = new HashMap<>();
	private volatile Supplier<Collection<Path>> fallbackActivePathsSupplier = Collections::emptyList;

	public NotesWatcher() {
		this(DEFAULT_DEBOUNCE_MS, msg -> {});
	}

	public NotesWatcher(long debounceMs, Consumer<String> warnLogger) {
		this.debounceNanos = TimeUnit.MILLISECONDS.toNanos(Math.max(0L, debounceMs));
		this.warnLogger = warnLogger != null ? warnLogger : msg -> {};
	}

	public void setFallbackActivePathsSupplier(Supplier<Collection<Path>> supplier) {
		this.fallbackActivePathsSupplier = supplier != null ? supplier : Collections::emptyList;
	}

	public boolean isRunning() {
		return running.get() || fallbackPolling;
	}

	/**
	 * Cancels and removes every {@link WatchKey} at or under {@code dir} (canonical comparison).
	 * Needed before renaming/deleting a watched folder on Windows, where open watch handles
	 * block the filesystem operation.
	 */
	public void unregisterSubtree(Path dir) {
		if (dir == null) {
			return;
		}
		Path canonDir = StoragePaths.canonicalize(dir);
		if (canonDir == null) {
			return;
		}
		synchronized (watchLock) {
			Iterator<Map.Entry<Path, WatchKey>> it = dirToKey.entrySet().iterator();
			while (it.hasNext()) {
				Map.Entry<Path, WatchKey> entry = it.next();
				Path keyCanon = StoragePaths.canonicalize(entry.getKey());
				Path toCompare = keyCanon != null ? keyCanon : entry.getKey();
				if (toCompare.equals(canonDir) || toCompare.startsWith(canonDir)) {
					WatchKey key = entry.getValue();
					key.cancel();
					keyToDir.remove(key);
					it.remove();
				}
			}
		}
	}

	public boolean isFallbackPolling() {
		return fallbackPolling;
	}

	public void start() {
		synchronized (watchLock) {
			if (running.get()) {
				return;
			}
			try {
				watchService = FileSystems.getDefault().newWatchService();
				running.set(true);
				fallbackPolling = false;
				watcherThread = new Thread(this::runLoop, "NotesMD-FileWatcher");
				watcherThread.setDaemon(true);
				watcherThread.start();
			} catch (IOException e) {
				warnLogger.accept("Failed to start WatchService (" + e.getMessage() + "); falling back to 2s polling of active notes.");
				fallbackPolling = true;
				loggedFallbackWarning = true;
			}
		}
	}

	public void stop() {
		synchronized (watchLock) {
			running.set(false);
			fallbackPolling = false;
			for (WatchKey key : keyToDir.keySet()) {
				key.cancel();
			}
			keyToDir.clear();
			dirToKey.clear();
			if (watchService != null) {
				try {
					watchService.close();
				} catch (IOException ignored) {
				}
				watchService = null;
			}
			if (watcherThread != null) {
				watcherThread.interrupt();
				watcherThread = null;
			}
			pending.clear();
			selfWrites.clear();
			lastPolledMtime.clear();
		}
	}

	public void updateRoots(Path newGlobalRoot, boolean newRecursiveGlobal, Path newScopeRoot, Path newConfigFile) {
		updateRoots(newGlobalRoot, newRecursiveGlobal, newScopeRoot, null, newConfigFile);
	}

	public void updateRoots(Path newGlobalRoot, boolean newRecursiveGlobal, Path newScopeRoot, Path newAttachmentsRoot, Path newConfigFile) {
		this.globalRoot = normalizePath(newGlobalRoot);
		this.recursiveGlobal = newRecursiveGlobal;
		this.scopeRoot = normalizePath(newScopeRoot);
		this.attachmentsRoot = normalizePath(newAttachmentsRoot);
		this.configFile = normalizePath(newConfigFile);
		this.configDir = this.configFile != null ? this.configFile.getParent() : null;

		synchronized (watchLock) {
			if (!running.get() && !fallbackPolling) {
				return;
			}
			if (watchService == null) {
				return;
			}
			Set<Path> desiredDirs = new HashSet<>();
			if (this.globalRoot != null && Files.isDirectory(this.globalRoot)) {
				if (this.recursiveGlobal) {
					collectNonDotDirs(this.globalRoot, desiredDirs);
				} else {
					desiredDirs.add(this.globalRoot);
				}
			}
			if (this.scopeRoot != null && Files.isDirectory(this.scopeRoot)) {
				collectNonDotDirs(this.scopeRoot, desiredDirs);
			}
			if (this.attachmentsRoot != null && Files.isDirectory(this.attachmentsRoot)) {
				collectNonDotDirs(this.attachmentsRoot, desiredDirs);
			}
			if (this.configDir != null && Files.isDirectory(this.configDir)) {
				desiredDirs.add(this.configDir);
			}

			// Cancel keys no longer desired
			Iterator<Map.Entry<Path, WatchKey>> it = dirToKey.entrySet().iterator();
			while (it.hasNext()) {
				Map.Entry<Path, WatchKey> entry = it.next();
				if (!desiredDirs.contains(entry.getKey())) {
					WatchKey key = entry.getValue();
					key.cancel();
					keyToDir.remove(key);
					it.remove();
				}
			}

			// Register new desired directories
			boolean anyFailed = false;
			for (Path dir : desiredDirs) {
				if (!dirToKey.containsKey(dir)) {
					if (!registerDirLocked(dir)) {
						anyFailed = true;
					}
				}
			}

			if (anyFailed) {
				overflowFlag.set(true);
				fallbackPolling = true;
				if (!loggedFallbackWarning) {
					loggedFallbackWarning = true;
					warnLogger.accept("WatchService registration failed (possibly inotify limit); falling back to 2s polling of pinned/open notes.");
				}
			} else {
				fallbackPolling = false;
			}
		}
	}

	public void recordSelfWrite(Path path) {
		if (path == null) {
			return;
		}
		Path norm = normalizePath(path);
		try {
			long mtime = Files.getLastModifiedTime(norm).toMillis();
			long size = Files.size(norm);
			recordSelfWrite(norm, mtime, size);
		} catch (IOException ignored) {
		}
	}

	public void recordSelfWrite(Path path, long mtimeMillis, long size) {
		if (path == null) {
			return;
		}
		selfWrites.put(normalizePath(path), new SelfWriteRecord(mtimeMillis, size, System.nanoTime()));
	}

	/**
	 * Drains events whose debounce window has elapsed.
	 * Must be called from the main thread (e.g. ClientTickEvents.END_CLIENT_TICK).
	 * Allocates nothing when idle.
	 */
	public DrainResult drainSettled() {
		return drainSettled(System.nanoTime());
	}

	DrainResult drainSettled(long nowNanos) {
		if (fallbackPolling && nowNanos - lastFallbackPollNanos >= FALLBACK_POLL_INTERVAL_NANOS) {
			lastFallbackPollNanos = nowNanos;
			pollFallbackPaths(nowNanos);
		}

		boolean overflowed = overflowFlag.getAndSet(false);
		if (pending.isEmpty()) {
			if (!overflowed) {
				return EMPTY_RESULT;
			}
			return new DrainResult(Collections.emptyList(), true);
		}

		List<FileChange> settled = null;
		for (Map.Entry<Path, PendingEvent> entry : pending.entrySet()) {
			PendingEvent ev = entry.getValue();
			if (nowNanos - ev.lastEventNanos >= debounceNanos) {
				if (pending.remove(entry.getKey(), ev)) {
					Path p = entry.getKey();
					if (isSuppressedSelfWrite(p, ev.kind, nowNanos)) {
						continue;
					}
					if (settled == null) {
						settled = new ArrayList<>();
					}
					settled.add(new FileChange(p, ev.kind, ev.isConfig));
				}
			}
		}

		cleanupExpiredSelfWrites(nowNanos);

		if ((settled == null || settled.isEmpty()) && !overflowed) {
			return EMPTY_RESULT;
		}
		return new DrainResult(settled != null ? settled : Collections.emptyList(), overflowed);
	}

	private static final DrainResult EMPTY_RESULT = new DrainResult(Collections.emptyList(), false);

	private boolean isSuppressedSelfWrite(Path path, EventKind kind, long nowNanos) {
		if (kind == EventKind.DELETE) {
			return false;
		}
		SelfWriteRecord rec = selfWrites.get(path);
		if (rec == null) {
			return false;
		}
		if (nowNanos - rec.recordedNanos > SELF_WRITE_TTL_NANOS) {
			selfWrites.remove(path, rec);
			return false;
		}
		try {
			if (!Files.exists(path)) {
				return false;
			}
			long mtime = Files.getLastModifiedTime(path).toMillis();
			long size = Files.size(path);
			// Allow slight filesystem mtime granularity differences (<= 2ms) while requiring exact byte size
			if (size == rec.size && Math.abs(mtime - rec.mtimeMillis) <= 2L) {
				return true;
			}
		} catch (IOException ignored) {
		}
		return false;
	}

	private void cleanupExpiredSelfWrites(long nowNanos) {
		if (selfWrites.isEmpty()) {
			return;
		}
		for (Map.Entry<Path, SelfWriteRecord> entry : selfWrites.entrySet()) {
			if (nowNanos - entry.getValue().recordedNanos > SELF_WRITE_TTL_NANOS) {
				selfWrites.remove(entry.getKey(), entry.getValue());
			}
		}
	}

	private void pollFallbackPaths(long nowNanos) {
		Set<Path> active = new HashSet<>();
		Collection<Path> supplied = fallbackActivePathsSupplier.get();
		if (supplied != null) {
			for (Path p : supplied) {
				if (p != null) {
					active.add(normalizePath(p));
				}
			}
		}
		if (configFile != null) {
			active.add(configFile);
		}
		for (Path p : active) {
			boolean isCfg = p.equals(configFile);
			if (!Files.exists(p)) {
				if (lastPolledMtime.remove(p) != null) {
					enqueue(p, EventKind.DELETE, isCfg, nowNanos);
				}
				continue;
			}
			try {
				long mtime = Files.getLastModifiedTime(p).toMillis();
				Long prev = lastPolledMtime.put(p, mtime);
				if (prev != null && prev.longValue() != mtime) {
					enqueue(p, EventKind.MODIFY, isCfg, nowNanos);
				}
			} catch (IOException ignored) {
			}
		}
	}

	private void runLoop() {
		while (running.get()) {
			WatchKey key;
			try {
				WatchService ws = this.watchService;
				if (ws == null) {
					break;
				}
				key = ws.take();
			} catch (InterruptedException | ClosedWatchServiceException e) {
				break;
			}

			Path dir;
			synchronized (watchLock) {
				dir = keyToDir.get(key);
			}
			if (dir == null) {
				key.reset();
				continue;
			}

			long nowNanos = System.nanoTime();
			for (WatchEvent<?> rawEvent : key.pollEvents()) {
				WatchEvent.Kind<?> kind = rawEvent.kind();
				if (kind == StandardWatchEventKinds.OVERFLOW) {
					overflowFlag.set(true);
					continue;
				}

				@SuppressWarnings("unchecked")
				Path name = ((WatchEvent<Path>) rawEvent).context();
				if (name == null) {
					continue;
				}
				String nameStr = name.toString();
				Path child = dir.resolve(name).normalize();

				// Check if this directory is solely watched for config/notes_md.json
				Path cfg = this.configFile;
				boolean isConfigFile = cfg != null && child.equals(cfg);
				boolean inNoteTree = isInsideNoteTree(dir);

				if (isConfigFile) {
					EventKind ek = mapKind(kind);
					if (ek != null) {
						enqueue(child, ek, true, nowNanos);
					}
					if (!inNoteTree) {
						continue;
					}
				}

				if (!inNoteTree) {
					continue;
				}

				// Ignore hidden/dot entries (including .obsidian, .trash, .git, .notes-md-tmp-*)
				if (nameStr.startsWith(".")) {
					continue;
				}

				if (kind == StandardWatchEventKinds.ENTRY_CREATE && Files.isDirectory(child)) {
					Path recursiveRoot = matchingRecursiveRoot(child);
					if (recursiveRoot != null) {
						registerSubtreeAndEmitCreatedFiles(child, recursiveRoot, nowNanos);
					}
					continue;
				}

				boolean imagesOnlyDir = isOnlyInAttachments(dir);

				if (kind == StandardWatchEventKinds.ENTRY_DELETE) {
					if (isRelevantFileName(nameStr) && (!imagesOnlyDir || StoragePaths.isImageFileName(nameStr))) {
						enqueue(child, EventKind.DELETE, false, nowNanos);
					} else if (!isRelevantFileName(nameStr)
							&& (unregisterDeletedSubtree(child) || matchingRecursiveRoot(child) != null)) {
						// Deleted directory inside a watched tree: notify main thread so NoteIndex.removeUnder runs.
						enqueue(child, EventKind.DELETE, false, nowNanos);
					}
					continue;
				}

				EventKind ek = mapKind(kind);
				if (ek != null && isRelevantFileName(nameStr)
						&& (!imagesOnlyDir || StoragePaths.isImageFileName(nameStr))) {
					enqueue(child, ek, false, nowNanos);
				}
			}

			boolean valid = key.reset();
			if (!valid) {
				synchronized (watchLock) {
					keyToDir.remove(key);
					dirToKey.remove(dir, key);
				}
			}
		}
	}

	private Path matchingRecursiveRoot(Path child) {
		Path g = this.globalRoot;
		if (recursiveGlobal && g != null && child.startsWith(g)) {
			return g;
		}
		Path s = this.scopeRoot;
		if (s != null && child.startsWith(s)) {
			return s;
		}
		Path a = this.attachmentsRoot;
		if (a != null && child.startsWith(a)) {
			return a;
		}
		return null;
	}

	private boolean unregisterDeletedSubtree(Path deletedDir) {
		boolean found = false;
		Path canonDeleted = StoragePaths.canonicalize(deletedDir);
		synchronized (watchLock) {
			Iterator<Map.Entry<Path, WatchKey>> it = dirToKey.entrySet().iterator();
			while (it.hasNext()) {
				Map.Entry<Path, WatchKey> entry = it.next();
				Path keyCanon = StoragePaths.canonicalize(entry.getKey());
				boolean under = entry.getKey().startsWith(deletedDir)
						|| (canonDeleted != null && keyCanon != null
								&& (keyCanon.equals(canonDeleted) || keyCanon.startsWith(canonDeleted)));
				if (under) {
					WatchKey k = entry.getValue();
					k.cancel();
					keyToDir.remove(k);
					it.remove();
					found = true;
				}
			}
		}
		return found;
	}

	/** True when {@code p} is under the attachments root only (not under global or scope roots). */
	private boolean isOnlyInAttachments(Path p) {
		if (p == null) {
			return false;
		}
		Path canon = StoragePaths.canonicalize(p);
		Path probe = canon != null ? canon : p;
		Path a = this.attachmentsRoot;
		if (a == null || !probe.startsWith(a)) {
			return false;
		}
		Path g = this.globalRoot;
		if (g != null && probe.startsWith(g)) {
			return false;
		}
		Path s = this.scopeRoot;
		return s == null || !probe.startsWith(s);
	}

	private boolean isUnderGlobalOrScope(Path p) {
		if (p == null) {
			return false;
		}
		Path canon = StoragePaths.canonicalize(p);
		Path probe = canon != null ? canon : p;
		Path g = this.globalRoot;
		if (g != null && probe.startsWith(g)) {
			return true;
		}
		Path s = this.scopeRoot;
		return s != null && probe.startsWith(s);
	}

	private void registerSubtreeAndEmitCreatedFiles(Path createdDir, Path baseRoot, long nowNanos) {
		Path canonCreated = StoragePaths.canonicalize(createdDir);
		if (canonCreated != null && isUnderGlobalOrScope(canonCreated)) {
			enqueue(canonCreated, EventKind.CREATE, false, nowNanos);
		}
		int depthRemaining = MAX_WATCH_DEPTH - depthRelativeTo(createdDir, baseRoot);
		if (depthRemaining <= 0) {
			return;
		}
		boolean imagesOnly = isOnlyInAttachments(createdDir);
		Set<Path> newDirs = new HashSet<>();
		List<Path> createdFiles = new ArrayList<>();
		try {
			Files.walkFileTree(createdDir, EnumSet.noneOf(FileVisitOption.class), depthRemaining, new SimpleFileVisitor<>() {
				@Override
				public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes attrs) {
					Path fn = d.getFileName();
					if (fn != null && fn.toString().startsWith(".")) {
						return FileVisitResult.SKIP_SUBTREE;
					}
					newDirs.add(StoragePaths.canonicalize(d));
					return FileVisitResult.CONTINUE;
				}

				@Override
				public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
					Path fn = file.getFileName();
					if (fn != null && isRelevantFileName(fn.toString())
							&& (!imagesOnly || StoragePaths.isImageFileName(fn.toString()))) {
						createdFiles.add(StoragePaths.canonicalize(file));
					}
					return FileVisitResult.CONTINUE;
				}

				@Override
				public FileVisitResult visitFileFailed(Path file, IOException exc) {
					return FileVisitResult.CONTINUE;
				}
			});
		} catch (IOException ignored) {
		}

		synchronized (watchLock) {
			if (running.get() && watchService != null) {
				for (Path d : newDirs) {
					if (!dirToKey.containsKey(d)) {
						if (!registerDirLocked(d)) {
							overflowFlag.set(true);
							fallbackPolling = true;
							if (!loggedFallbackWarning) {
								loggedFallbackWarning = true;
								warnLogger.accept("WatchService registration failed for new folder " + d + "; falling back to 2s polling.");
							}
						}
					}
				}
			}
		}

		for (Path f : createdFiles) {
			enqueue(f, EventKind.CREATE, false, nowNanos);
		}
	}

	private void enqueue(Path path, EventKind kind, boolean isConfig, long nowNanos) {
		if (!running.get() && !fallbackPolling) {
			return;
		}
		pending.compute(path, (k, existing) -> {
			if (existing == null) {
				return new PendingEvent(kind, nowNanos, isConfig);
			}
			// Merge CREATE+MODIFY -> CREATE; MODIFY+DELETE -> DELETE; DELETE+CREATE -> MODIFY (atomic replace)
			EventKind merged = kind;
			if (existing.kind == EventKind.CREATE && kind == EventKind.MODIFY) {
				merged = EventKind.CREATE;
			} else if (existing.kind == EventKind.DELETE && kind == EventKind.CREATE) {
				merged = EventKind.MODIFY;
			}
			return new PendingEvent(merged, nowNanos, existing.isConfig || isConfig);
		});
	}

	private boolean isInsideNoteTree(Path dir) {
		Path g = this.globalRoot;
		if (g != null && (dir.equals(g) || (recursiveGlobal && dir.startsWith(g)))) {
			return true;
		}
		Path a = this.attachmentsRoot;
		if (a != null && (dir.equals(a) || dir.startsWith(a))) {
			return true;
		}
		Path s = this.scopeRoot;
		return s != null && (dir.equals(s) || dir.startsWith(s));
	}

	private boolean registerDirLocked(Path dir) {
		if (watchService == null || !Files.isDirectory(dir)) {
			return true;
		}
		try {
			WatchKey key = dir.register(
					watchService,
					StandardWatchEventKinds.ENTRY_CREATE,
					StandardWatchEventKinds.ENTRY_MODIFY,
					StandardWatchEventKinds.ENTRY_DELETE
			);
			keyToDir.put(key, dir);
			dirToKey.put(dir, key);
			return true;
		} catch (IOException e) {
			return false;
		}
	}

	private static void collectNonDotDirs(Path root, Set<Path> out) {
		try {
			Files.walkFileTree(root, EnumSet.noneOf(FileVisitOption.class), MAX_WATCH_DEPTH, new SimpleFileVisitor<>() {
				@Override
				public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
					if (!dir.equals(root)) {
						Path fn = dir.getFileName();
						if (fn != null && fn.toString().startsWith(".")) {
							return FileVisitResult.SKIP_SUBTREE;
						}
					}
					out.add(StoragePaths.canonicalize(dir));
					return FileVisitResult.CONTINUE;
				}

				@Override
				public FileVisitResult visitFileFailed(Path file, IOException exc) {
					return FileVisitResult.CONTINUE;
				}
			});
		} catch (IOException ignored) {
		}
	}

	private static int depthRelativeTo(Path child, Path root) {
		if (root == null || !child.startsWith(root)) {
			return 0;
		}
		return root.relativize(child).getNameCount();
	}

	private static EventKind mapKind(WatchEvent.Kind<?> kind) {
		if (kind == StandardWatchEventKinds.ENTRY_CREATE) {
			return EventKind.CREATE;
		}
		if (kind == StandardWatchEventKinds.ENTRY_MODIFY) {
			return EventKind.MODIFY;
		}
		if (kind == StandardWatchEventKinds.ENTRY_DELETE) {
			return EventKind.DELETE;
		}
		return null;
	}

	private static boolean isRelevantFileName(String name) {
		if (name == null || name.isEmpty() || name.startsWith(".")) {
			return false;
		}
		int dot = name.lastIndexOf('.');
		if (dot <= 0 || dot == name.length() - 1) {
			return false;
		}
		String ext = name.substring(dot + 1).toLowerCase(Locale.ROOT);
		return ext.equals("md") || ext.equals("txt")
				|| ext.equals("png") || ext.equals("jpg") || ext.equals("jpeg")
				|| ext.equals("gif") || ext.equals("bmp");
	}

	private static Path normalizePath(Path p) {
		return StoragePaths.canonicalize(p);
	}

}
