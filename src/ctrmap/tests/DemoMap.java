package ctrmap.tests;

import ctrmap.formats.containers.GR;
import ctrmap.formats.gfcollision.GRCollisionFile;
import ctrmap.formats.tilemap.PaintedGeometry;
import ctrmap.formats.tilemap.TilePalette;
import ctrmap.formats.tilemap.Tilemap;
import ctrmap.humaninterface.TileMapPanel;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import javax.swing.SwingUtilities;

/**
 * The practice region is an original diagram made from ORAS movement flags.
 * No textures, model geometry, game files or workspace are required. The two
 * house symbols use furniture for their orange roofs and walls for the doors.
 * They are exercises in editing individual flags, with no events or interiors.
 * A new, private GR is created each time and automatically deleted on exit.
 */
public final class DemoMap {
	private DemoMap() {}

	private static final String[] ROWS = {
		"#################ss#######~~~###########",
		"#################ss#######~~~###########",
		"###.###.###.###.#ss.###.##www##.###.####",
		"##...#...#...#...ss..#...#www#..###..###",
		"##...^^^.....^^..ss..^^...www..^####..##",
		"###.#^^^^...^^.^.ss.^^^...~~~..^.###.###",
		"######^^....^.^^.ss.^^.~~~~~~~~...#..###",
		"##.###.......^^^.ss...~~~~~~~~~~~.....##",
		"##..#.......^^^^.ss...~~~~~~~~#~~~....##",
		"###.....ooo..^^..ss..~~~==~~~###~~~..###",
		"##^....ooooo.....ss=======~~~###~~~..###",
		"##^..^ooooooo..ssss=======~~~sss~~~^..##",
		"##..^^ooooooo..ssss...~~==~~~~~~~~^^..##",
		"###.^^=ii=ii=..ss.^....~~~~~~~~~~~...###",
		"###.^^=ii=ii=..ss......~~~~~~~~~.....###",
		"##......ss.....ss..#...^.~~~~~~....#..##",
		"##......ss.....ss.###..^..~~~.^^..###.##",
		"sssssssssssssssss.###....~~~~..^^.######",
		"sssssssssssssssss..#....~~~~.......#.###",
		"#####..........ss..^^..~~~~..^^^^^^...##",
		"##.#.vvvvvvvvv.ss...^.~~~~...^^^^^#^..##",
		"###...........#ssss...~~~...^^.^^###.###",
		"###..^^......##ssss...~~~....^^^^.##.###",
		"##...^^^^^^^^###.ss...~~~.........#...##",
		"##..^^^^.^^^^^#..ssss======sssssssssssss",
		"###.^^^^^^^.^^...ssss======sssssssssssss",
		"###.^^^^^^^^^^...ss.....~~~.........ss##",
		"##...^^.^^^^^....ss^^...~~~~...ooo..ss##",
		"##............^^.ss^^^...~~~..ooooo.ss##",
		"###..^^^^......^.ss..^...~~~.oooooooss##",
		"###.^.^^#^..>^...ss......~~~.oooooooss##",
		"##..#^^###..>^^..ss...^.~~~~.=ii=ii=ss##",
		"##.###^###..>^^..ssss.^~~~~..=ii=ii=ss##",
		"######^^#^..>^^..ssss..~~~....^.ssssss##",
		"###.#^^^^...>^^....ss..~~~..##^^ssssss##",
		"##........#........ss.~~~..##..........#",
		"###...#..###..#...#ss.~~~.#####...#...##",
		"####.###.###.###.##ss#~~~#######.###.###",
		"###################ss#~~~###############",
		"###################ss#~~~###############",
	};

	private static TilePalette tile(char symbol) {
		switch (symbol) {
			case '.': return TilePalette.GRASS;
			case '^': return TilePalette.TALL_GRASS;
			case 's': return TilePalette.SAND;
			case '~': return TilePalette.WATER;
			case 'w': return TilePalette.WATERFALL;
			case '=': return TilePalette.WALKWAY;
			case 'i': return TilePalette.INDOOR;
			case 'v': return TilePalette.LEDGE_S;
			case '>': return TilePalette.LEDGE_E;
			case '#': return TilePalette.ROCK;
			case 'o': return TilePalette.ROCK; // Furniture blocks movement too.
			default: throw new IllegalArgumentException("Unknown practice tile " + symbol);
		}
	}

	/** A new grid in painter order, [row][column]. Furniture counts as a solid tile. */
	public static TilePalette[][] layout() {
		int n = PaintedGeometry.DIM;
		TilePalette[][] grid = new TilePalette[n][n];
		for (int y = 0; y < n; y++) {
			for (int x = 0; x < n; x++) {
				grid[y][x] = tile(ROWS[y].charAt(x));
			}
		}
		return grid;
	}

	private static byte[] movement() {
		TilePalette[][] grid = layout();
		ByteBuffer out = ByteBuffer.allocate(Tilemap.REGION_BYTES).order(ByteOrder.LITTLE_ENDIAN);
		out.putShort((short) PaintedGeometry.DIM).putShort((short) PaintedGeometry.DIM);
		for (int y = 0; y < grid.length; y++) {
			for (int x = 0; x < grid[y].length; x++) {
				if (ROWS[y].charAt(x) == 'o') {
					out.put(new byte[]{1, 0, 0x0E, (byte) 0xD4});
				} else {
					for (int b : grid[y][x].tuple) {
						out.put((byte) b);
					}
				}
			}
		}
		return out.array();
	}

	/** A BCH header with an empty object directory. No game model is needed. */
	private static byte[] emptyScene() {
		ByteBuffer bch = ByteBuffer.allocate(384).order(ByteOrder.LITTLE_ENDIAN);
		bch.put(new byte[]{'B', 'C', 'H', 0, 0x21, 0x21, 0, 0});
		bch.putInt(128);
		for (int i = 0; i < 5; i++) {
			bch.putInt(bch.capacity());
		}
		bch.putInt(bch.capacity() - 128);
		return bch.array();
	}

	public static GR create() throws IOException {
		FakeGameFiles files = new FakeGameFiles();
		GR region = new GR(new File(files.scratch(), "Practice.gr"), 7, files);
		region.storeFile(0, movement());
		region.storeFile(1, emptyScene());
		GRCollisionFile.blank(region).write();
		return region;
	}

	/** Call only on a fresh or practice editor. False means the user cancelled. */
	public static boolean load(TileMapPanel panel) {
		if (!SwingUtilities.isEventDispatchThread()) {
			throw new IllegalStateException("Open the practice map on the Swing event thread.");
		}
		try {
			GR region = create();
			panel.loadTileMap(region);
			if (panel.mainGR != region) {
				return false;
			}
			// A first loose-region load sets 'loaded' after its scale request.
			panel.scaleImage(1.0);
			return true;
		} catch (IOException ex) {
			throw new IllegalStateException("Cannot create the temporary practice map.", ex);
		}
	}
}
