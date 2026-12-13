package ctrmap.tests;

import ctrmap.LoadedZone;
import ctrmap.formats.containers.GR;
import ctrmap.formats.gfcollision.GRCollisionFile;
import ctrmap.formats.h3d.BCHFile;
import ctrmap.formats.propdata.GRPropData;
import ctrmap.formats.tilemap.EditorTileset;
import ctrmap.formats.tilemap.TilePalette;
import ctrmap.formats.tilemap.TileTemplate;
import ctrmap.formats.tilemap.Tilemap;
import ctrmap.humaninterface.CollEditPanel;
import ctrmap.humaninterface.TileMapPanel;
import ctrmap.humaninterface.UndoHistory;
import ctrmap.humaninterface.tools.ToolSelection;
import ctrmap.resources.ResourceAccess;
import ctrmap.util.Bytes;
import java.awt.GraphicsEnvironment;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;

/** Run without a game. With a display, also exercise a real panel and its document history. */
public final class DemoMapTest {
	private static void require(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}

	public static void main(String[] args) throws Exception {
		EditorTileset palette = new EditorTileset(ResourceAccess.getStream("OrasTileset.mets"));
		Set<Integer> entries = new HashSet<>();
		for (TileTemplate t : palette.tiles) {
			require(entries.add(t.binary), "Duplicate movement bytes for " + t.name);
			require(palette.getTemplate(t.cat1, t.cat2, t.name) == t, "Duplicate label " + t.name);
			require(t.cat1 < 3 && t.cat2 < 4, "Inaccessible category " + t.name);
		}
		for (TilePalette paint : TilePalette.values()) {
			int binary = 0;
			for (int b : paint.tuple) {
				binary = (binary << 8) | b;
			}
			require(entries.contains(binary), "Missing movement brush for " + paint);
		}

		GR region = DemoMap.create();
		Tilemap tiles = new Tilemap(region, palette);
		byte[] initial = region.getFile(0);
		require(initial.length == Tilemap.REGION_BYTES, "Unpadded tilemap");
		require(Arrays.equals(initial, tiles.assembleTilemap()), "Initial round trip");
		require(new BCHFile(region.getFile(1)).errorlevel == 0, "Unreadable scene");
		require(GRCollisionFile.read(region).getHeightAtPoint(15, 19) == 0, "Invalid floor");
		require(new GRPropData(region).unreadable == null, "Unreadable prop table");
		for (int y = 0; y < 40; y++) {
			for (int x = 0; x < 40; x++) {
				int tile = Bytes.ba2int(tiles.getTileData(x, y));
				require(entries.contains(tile), "Unrecognized practice cell");
				require(palette.colorOf(tile).getRGB() == tiles.getImage().getRGB(x * 10, y * 10), "Map color");
			}
		}
		tiles.setTileData(0, 0, tiles.getTileData(17, 0));
		require(!Arrays.equals(initial, tiles.assembleTilemap()), "Did not change the selected tile");
		tiles.discard();
		require(Arrays.equals(initial, tiles.assembleTilemap()), "Discard failed");
		System.out.println("PASS practice region, " + entries.size() + " explicit behaviors, 1600 cells and discard");
		if (!GraphicsEnvironment.isHeadless()) {
			SwingUtilities.invokeAndWait(() -> panelTest(palette));
		} else {
			System.out.println("SKIP visible map checks (no display)");
		}
	}

	private static void panelTest(EditorTileset palette) {
		ToolSelection tools = new ToolSelection();
		UndoHistory history = new UndoHistory(Collections::emptyList, Collections::emptyList);
		TileMapPanel map = new TileMapPanel(new LoadedZone(), tools, new RecordingScene(),
				new JScrollPane(), new CollEditPanel(tools, history), palette);
		map.useHistory(history, () -> map.scaleImage(1));
		require(DemoMap.load(map), "Did not load");
		require(map.loaded && map.width == 40 && map.height == 40, "Wrong dimensions");
		Tilemap region = map.getRegionForTile(0, 0);
		require(map.tilemapScaledImage.getRGB(0, 0) == palette.colorOf(0x21000001).getRGB(), "First display");
		history.settle();
		byte[] was = region.getTileData(0, 0).clone();
		byte[] sand = region.getTileData(17, 0).clone();
		region.setTileData(0, 0, sand);
		history.settle();
		require(history.undo() && Arrays.equals(was, region.getTileData(0, 0)), "Undo");
		require(history.redo() && Arrays.equals(sand, region.getTileData(0, 0)), "Redo");
		require(map.saveTileMap(false), "Save");
		require(Arrays.equals(sand, new Tilemap(map.mainGR).getTileData(0, 0)), "Reopen");
		require(DemoMap.load(map), "Second load");
		require(Arrays.equals(was, map.getRegionForTile(0, 0).getTileData(0, 0)), "Practice maps not isolated");
		System.out.println("PASS panel load, first display, edit, undo, redo, temporary save, reopen and reset");
	}
}
