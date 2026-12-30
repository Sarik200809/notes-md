package dev.sarik.notesmd.util;

import java.util.Locale;
import java.util.Optional;

import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;

/**
 * Null-safe helpers for formatting in-game player location snippets and filename text.
 */
public final class WorldTextUtils {

	private WorldTextUtils() {
	}

	public static String formatCoordinates(Minecraft mc) {
		return Optional.ofNullable(mc)
				.map(client -> client.player)
				.map(player -> player.getBlockX() + ", " + player.getBlockY() + ", " + player.getBlockZ())
				.orElse("");
	}

	public static String formatChunk(Minecraft mc) {
		return Optional.ofNullable(mc)
				.map(client -> client.player)
				.map(player -> player.chunkPosition().x() + ", " + player.chunkPosition().z())
				.orElse("");
	}

	public static String formatBiome(Minecraft mc) {
		if (mc == null || mc.level == null || mc.player == null) {
			return "";
		}
		Biome biome = mc.level.getBiome(mc.player.blockPosition()).value();
		return formatBiome(mc.level, biome);
	}

	public static String formatBiome(Level level, Biome biome) {
		if (level == null || biome == null) {
			return "";
		}
		Optional<? extends Registry<Biome>> registry = level.registryAccess().lookup(Registries.BIOME);
		Optional<Identifier> key = registry.map(reg -> reg.getKey(biome));
		if (key.isEmpty()) {
			return "";
		}
		String localized = I18n.get(Util.makeDescriptionId("biome", key.get()));
		return splitCamelCase(localized);
	}

	public static String stripExtension(String fileName) {
		if (fileName == null) {
			return "";
		}
		int dot = fileName.lastIndexOf('.');
		int slash = Math.max(fileName.lastIndexOf('/'), fileName.lastIndexOf('\\'));
		return dot > slash + 1 ? fileName.substring(0, dot) : fileName;
	}

	public static String extensionOf(String fileName) {
		if (fileName == null) {
			return "";
		}
		int dot = fileName.lastIndexOf('.');
		int slash = Math.max(fileName.lastIndexOf('/'), fileName.lastIndexOf('\\'));
		if (dot <= slash + 1 || dot == fileName.length() - 1) {
			return "";
		}
		return fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
	}

	/** Replaces characters illegal in filesystem paths with '~' for world/server folder names. */
	public static String sanitizePathSegment(String raw) {
		if (raw == null || raw.isEmpty()) {
			return "";
		}
		String result = raw;
		for (char c : SharedConstants.ILLEGAL_FILE_CHARACTERS) {
			result = result.replace(c, '~');
		}
		return result;
	}

	private static String splitCamelCase(String text) {
		if (text == null || text.isEmpty()) {
			return "";
		}
		StringBuilder out = new StringBuilder(text.length() + 4);
		char prev = ' ';
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (Character.isUpperCase(c) && Character.isLowerCase(prev) && Character.isAlphabetic(prev)) {
				out.append(' ');
			}
			out.append(c);
			prev = c;
		}
		return out.toString();
	}

}
