package ctrmap.formats.zone;

import ctrmap.formats.containers.ContainerBytes;
import ctrmap.formats.containers.ZO;
import ctrmap.formats.garc.LZ11;
import ctrmap.util.LittleEndian;
import java.io.IOException;
import java.nio.file.Files;

/** Buffer sizes measured in the Omega Ruby field loader. */
public final class ZoneBudget {
	// Independent strict comparisons for the compressed entry at 0x2d97e8
	// and the decoded ZO at 0x2d9834. Retail zone 83 uses 8544 and 17416.
	private static final int ZONE_LIMIT = 0x4a58;
	// The dialogue loader clears this much space before reading the text
	// entry (0x2fef88). Leave the boundary itself free as a precaution.
	private static final int STORY_LIMIT = 0x9000;

	private ZoneBudget() {}

	/** Check both buffers independently. A highly repetitive file can fit in just the first. */
	public static void check(int zoneId, byte[] rawZo) {
		check(Integer.toString(zoneId), rawZo);
	}

	private static void check(String id, byte[] rawZo) {
		checkSize(id, rawZo.length, "uncompressed");
		checkSize(id, LZ11.compress(rawZo).length, "compressed");
	}

	private static void checkSize(String id, long bytes, String form) {
		if (bytes >= ZONE_LIMIT) {
			throw new IllegalStateException("Map " + id + " uses " + bytes + " bytes " + form
					+ ". Each map must fit in 19,031 bytes both compressed and uncompressed."
					+ " Remove some events or shorten the map script before saving.");
		}
	}

	/**
	 * Preview the complete ZO before saving the first part. Null replacements
	 * keep the latest bytes on disk, including another editor's work. Include
	 * the offset table and all trailing subfiles in both measurements.
	 */
	public static void check(ZO file, byte[] header, byte[] entities, byte[] script) {
		String id = file.getOriginFile().getName();
		byte[] raw;
		try {
			raw = Files.readAllBytes(file.getOriginFile().toPath());
		} catch (IOException ex) {
			throw new IllegalStateException("Could not read map " + id + " to check its size. " + ex.getMessage(), ex);
		}
		int[] offsets = ContainerBytes.offsets(raw);
		if (offsets == null || offsets.length < 4 || offsets[0] < 4 + 4 * offsets.length
				|| offsets[offsets.length - 1] > raw.length) {
			throw new IllegalStateException("Map " + id + " has an incomplete subfile table.");
		}
		byte[][] replacements = {header, entities, script};
		long size = offsets[0];
		for (int i = 0; i + 1 < offsets.length; ++i) {
			if (offsets[i + 1] < offsets[i]) {
				throw new IllegalStateException("Map " + id + " has invalid subfile offsets.");
			}
			size += i < replacements.length && replacements[i] != null
					? replacements[i].length : offsets[i + 1] - offsets[i];
		}
		checkSize(id, size, "uncompressed");
		// ZO uses unpadded subfiles. Match storeFile's zero-filled gap
		// between the table and the start of the first subfile.
		byte[] result = new byte[(int) size];
		System.arraycopy(raw, 0, result, 0, 8);
		int cursor = offsets[0];
		for (int i = 0; i + 1 < offsets.length; ++i) {
			byte[] replacement = i < replacements.length ? replacements[i] : null;
			int length = replacement == null ? offsets[i + 1] - offsets[i] : replacement.length;
			System.arraycopy(replacement == null ? raw : replacement, replacement == null ? offsets[i] : 0,
					result, cursor, length);
			cursor += length;
			LittleEndian.putI32(result, 4 + 4 * (i + 1), cursor);
		}
		check(id, result);
	}

	public static void checkStory(int textId, int bytes) {
		if (bytes >= STORY_LIMIT) {
			throw new IllegalStateException("Story text " + textId + " uses " + bytes
					+ " bytes. Shorten its dialogue to keep the file under 36,864 bytes.");
		}
	}
}
