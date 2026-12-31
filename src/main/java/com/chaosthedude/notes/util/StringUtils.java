package com.chaosthedude.notes.util;

import java.util.Optional;

import net.minecraft.SharedConstants;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.Util;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;

public final class StringUtils {

	public static final char[] FILTER_CHARS = TextPreserve.FILTER_CHARS;

	public static String filter(String s) {
		return TextPreserve.filter(s);
	}

	public static String filterFileName(String s) {
		String filtered = s;
		for (char c : SharedConstants.ILLEGAL_FILE_CHARACTERS) {
			filtered = filtered.replace(String.valueOf(c), "~");
		}

		return filtered;
	}

	public static String fixBiomeName(Level level, Biome biome) {
		final Optional<ResourceLocation> optionalID = getKeyForBiome(level, biome);
		if (optionalID.isPresent()) {
			final String original = I18n.get(Util.makeDescriptionId("biome", optionalID.get()));
			String fixed = "";
			char pre = ' ';
			for (int i = 0; i < original.length(); i++) {
				final char c = original.charAt(i);
				if (Character.isUpperCase(c) && Character.isLowerCase(pre) && Character.isAlphabetic(pre)) {
					fixed = fixed + " ";
				}
				fixed = fixed + String.valueOf(c);
				pre = c;
			}
			return fixed;
		}
		
		return "";
	}
	
	private static Optional<? extends Registry<Biome>> getBiomeRegistry(Level level) {
		return level.registryAccess().registry(Registries.BIOME);
	}

	private static Optional<ResourceLocation> getKeyForBiome(Level level, Biome biome) {
		return getBiomeRegistry(level).isPresent() ? Optional.of(getBiomeRegistry(level).get().getKey(biome)) : Optional.empty();
	}

}
