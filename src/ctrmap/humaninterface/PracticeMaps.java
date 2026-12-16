package ctrmap.humaninterface;

import ctrmap.Ui;
import ctrmap.formats.tilemap.TilePalette;
import ctrmap.formats.tilemap.Tilemap;
import ctrmap.tests.DemoMap;
import ctrmap.util.Bytes;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.zip.CRC32;

/**
 * A practice document belongs to one map view and one synthetic region. Only
 * tile behaviours persist. No archive, zone or game workspace is used for saves.
 */
public final class PracticeMaps {
	public static final String[] NAMES = {"Brookbend", "Tidal Inlet", "Open Field"};
	private static final String[] FILES = {"Brookbend.p3m", "Tidal-Inlet.p3m", "Open-Field.p3m"};
	private static final int SIZE = 40;
	private static final int LENGTH = SIZE * SIZE * 4;
	private static final int MAGIC = 0x50334D01; // P3M, version 1
	private static final Object KEY = new Object();

	private final int index;
	private final Tilemap region;
	private byte[] baseline;
	private boolean saved;

	private PracticeMaps(int index, Tilemap region, byte[] baseline, boolean saved) {
		this.index = index;
		this.region = region;
		this.baseline = baseline;
		this.saved = saved;
	}

	private static Path file(int index) {
		return Paths.get(System.getProperty("user.home"), "Porymap3D", "Practice", FILES[index]);
	}

	private static PracticeMaps current(TileMapPanel panel) {
		PracticeMaps doc = (PracticeMaps) panel.getClientProperty(KEY);
		return doc != null && panel.loaded && doc.region == panel.getRegionForTile(0, 0) ? doc : null;
	}

	/** Caller confirms a reset, or calls askToSave before switching documents. */
	public static boolean open(TileMapPanel panel, int index, boolean restored) {
		PracticeMaps old = current(panel);
		if (index < 0 || index >= NAMES.length || (panel.loaded && old == null)) {
			return false;
		}
		if (old != null && (restored || index != old.index) && dirty(panel) && !askToSave(panel, old.index)) {
			return false;
		}
		boolean previousFlag = old != null && old.region.modified;
		try {
			// Validate before replacing the visible map. A failed load keeps the old document.
			byte[] saved = read(index);
			if (old != null) {
				old.region.modified = false; // the GR loader must never save a practice edit
			}
			if (!DemoMap.load(panel)) {
				return false;
			}
			Tilemap region = panel.getRegionForTile(0, 0);
			byte[] visible = restored && saved != null ? saved : index == 0 ? snapshot(region) : template(index);
			PracticeMaps doc = new PracticeMaps(index, region, saved != null ? saved : visible, saved != null);
			panel.putClientProperty(KEY, doc);
			doc.show(panel, visible);
			return true;
		} catch (IOException | RuntimeException ex) {
			Ui.error(panel, "Could not open " + NAMES[index] + ".\n" + Ui.reason(ex), "Practice map");
			return false;
		} finally {
			if (old != null && old == current(panel)) {
				old.region.modified = previousFlag;
			}
		}
	}

	/** Undoing back to the saved tiles must also remove the unsaved indication. */
	public static boolean dirty(TileMapPanel panel) {
		PracticeMaps doc = current(panel);
		if (doc == null || !doc.region.modified) {
			return false;
		}
		int offset = 0;
		for (int y = 0; y < SIZE; y++) {
			for (int x = 0; x < SIZE; x++) {
				for (byte b : doc.region.getTileData(x, y)) {
					if (b != doc.baseline[offset++]) {
						return true;
					}
				}
			}
		}
		return false;
	}

	public static boolean askToSave(TileMapPanel panel, int index) {
		PracticeMaps doc = current(panel);
		if (doc == null || doc.index != index) {
			return !panel.loaded;
		}
		if (!dirty(panel)) {
			doc.region.modified = false;
			return true;
		}
		switch (Ui.askToKeep(true, NAMES[index], () -> doc.show(panel, doc.baseline))) {
			case SAVE: return save(panel, index);
			case DISCARD: return true;
			default: return false;
		}
	}

	public static boolean save(TileMapPanel panel, int index) {
		PracticeMaps doc = current(panel);
		if (doc == null || doc.index != index) {
			Ui.error(panel, "Select a practice map before saving it.", "Practice map");
			return false;
		}
		try {
			Path target = file(index);
			if (!Arrays.equals(read(index), doc.saved ? doc.baseline : null)) {
				throw new IOException("The saved copy changed outside this window. It was left untouched.");
			}
			byte[] data = snapshot(doc.region);
			ByteBuffer out = ByteBuffer.allocate(12 + LENGTH);
			out.putInt(MAGIC).putInt(index).putInt(checksum(data)).put(data);
			Files.createDirectories(target.getParent());
			Bytes.replaceFile(target.toFile(), out.array());
			doc.baseline = data;
			doc.saved = true;
			doc.region.modified = false;
			return true;
		} catch (IOException | RuntimeException ex) {
			Ui.error(panel, "Could not save " + NAMES[index] + ".\n" + Ui.reason(ex), "Practice map");
			return false;
		}
	}

	private static int checksum(byte[] data) {
		CRC32 crc = new CRC32();
		crc.update(data);
		return (int) crc.getValue();
	}

	/** Big-endian magic/version, map number and CRC32, followed by row-major tile tuples. */
	private static byte[] read(int index) throws IOException {
		Path path = file(index);
		if (Files.notExists(path)) {
			return null;
		}
		byte[] data = new byte[LENGTH];
		try (DataInputStream in = new DataInputStream(Files.newInputStream(path))) {
			if (Files.size(path) != 12 + LENGTH || in.readInt() != MAGIC || in.readInt() != index) {
				throw new IOException("This practice file has an invalid size, version or map number.\n" + path);
			}
			int crc = in.readInt();
			in.readFully(data);
			if (in.read() != -1 || checksum(data) != crc) {
				throw new IOException("The practice file failed its integrity check.\n" + path);
			}
		}
		// Version 0.1 used a water tuple for its practice-only tall grass brush.
		// Upgrade those files in memory, never rewrite a user's retail movement data.
		for (int i = 0; i < data.length; i += 4) {
			if (data[i] == 6 && data[i+1] == 0 && data[i+2] == 0x18 && data[i+3] == 0x3D) {
				for (int b = 0; b < 4; b++) data[i+b] = (byte)TilePalette.TALL_GRASS.tuple[b];
			}
		}
		return data;
	}

	private static byte[] snapshot(Tilemap region) {
		ByteBuffer out = ByteBuffer.allocate(LENGTH);
		for (int y = 0; y < SIZE; y++) {
			for (int x = 0; x < SIZE; x++) {
				out.put(region.getTileData(x, y));
			}
		}
		return out.array();
	}

	private void show(TileMapPanel panel, byte[] data) {
		int offset = 0;
		for (int y = 0; y < SIZE; y++) {
			for (int x = 0; x < SIZE; x++) {
				System.arraycopy(data, offset, region.getTileData(x, y), 0, 4);
				offset += 4;
			}
		}
		region.updateImage();
		region.modified = !Arrays.equals(data, baseline);
		panel.scaleImage(panel.tilemapScale);
	}

	private static byte[] template(int index) {
		ByteBuffer out = ByteBuffer.allocate(LENGTH);
		for (int y = 0; y < SIZE; y++) {
			for (int x = 0; x < SIZE; x++) {
				TilePalette tile = index == 1 ? inlet(x, y) : TilePalette.GRASS;
				for (int b : tile.tuple) {
					out.put((byte) b);
				}
			}
		}
		return out.array();
	}

	/** A sheltered bay with two islands, a wooden causeway and a fishing pier. */
	private static TilePalette inlet(int x, int y) {
		if ((x == 12 || x == 13) && y < 11 || (x == 9 || x == 10) && y > 13 && y < 21) {
			return TilePalette.SAND;
		}
		if ((x == 9 || x == 10) && y >= 21 && y <= 30 || x >= 7 && x <= 12 && y >= 29 && y <= 30
				|| y >= 11 && y <= 12 && x >= 16 && x < 28 || x >= 29 && x <= 30 && y >= 15 && y < 27) {
			return TilePalette.WALKWAY;
		}
		if ((y == 11 || y == 12) && x < 16 || x >= 28 && x <= 31 && y >= 11 && y <= 14) {
			return TilePalette.DEEP_SAND;
		}
		double shore = Math.min(Math.hypot(x - 2, y - 1) - 14, Math.hypot(x - 9, y - 12) - 8);
		shore = Math.min(shore, Math.min(Math.hypot(x - 30, y - 11) - 5, Math.hypot(x - 29, y - 30) - 7));
		shore += 0.6 * Math.sin(x * .9) + 0.4 * Math.cos(y * 1.1);
		if (shore > 2) {
			return (x - 17) * (x - 17) + (y - 23) * (y - 23) <= 2 || x == 15 && y == 25
					|| (x - 3) * (x - 3) + (y - 36) * (y - 36) <= 4 ? TilePalette.ROCK : TilePalette.WATER;
		}
		if (shore > 0) {
			return TilePalette.SAND;
		}
		if (x < 8 && y < 3 || x < 3 && y < 9 || x >= 29 && x <= 33 && y >= 31 && y <= 33) {
			return TilePalette.ROCK;
		}
		if ((x < 11 && y < 9 || x < 6 && y > 14 || x >= 30 && y <= 9 || x >= 24 && y >= 30)
				&& (x * 13 + y * 7) % 17 < 14) {
			return TilePalette.TALL_GRASS;
		}
		return TilePalette.GRASS;
	}
}
