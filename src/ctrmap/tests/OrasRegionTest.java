package ctrmap.tests;

import ctrmap.LoadedZone;
import ctrmap.formats.scripts.GFLPawnScript;
import ctrmap.WorkspaceIntegrity;
import ctrmap.WorkspaceSession;
import ctrmap.formats.containers.GR;
import ctrmap.formats.containers.ZO;
import ctrmap.formats.garc.GARC;
import ctrmap.formats.garc.LZ11;
import ctrmap.formats.mapmatrix.MapMatrix;
import ctrmap.formats.tilemap.EditorTileset;
import ctrmap.formats.tilemap.Tilemap;
import ctrmap.formats.zone.Zone;
import ctrmap.gamedef.ArchiveType;
import ctrmap.gamedef.GameProfile;
import ctrmap.gamedef.GameType;
import ctrmap.humaninterface.CollEditPanel;
import ctrmap.humaninterface.TileMapPanel;
import ctrmap.humaninterface.UndoHistory;
import ctrmap.humaninterface.tools.ToolSelection;
import ctrmap.resources.ResourceAccess;
import java.awt.GraphicsEnvironment;
import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;

import static ctrmap.gamedef.ArchiveType.*;

/**
 * Synthetic ORAS archives, including two linked regions in a matrix. Exercises
 * the editor's actual game format writers without loading or requiring a ROM.
 * With a display the UI branch also loads and saves through TileMapPanel.
 */
public final class OrasRegionTest {
	private static final GameProfile PROFILE = GameProfile.of(GameType.ORAS);
	private static final byte[] WATER = {0x06, 0x00, 0x1A, 0x3D};
	private static final int X = 17, Y = 3;

	public static void main(String[] args) throws Exception {
		inspectedScript();
		roundTrip(false);
		roundTrip(true);
		System.out.println("PASS synthetic ORAS archives, " +
			(GraphicsEnvironment.isHeadless() ? "serializer only" : "Swing panel and serializer"));
	}

	/** Opening the script inspector while painting must not recode untouched script data. */
	private static void inspectedScript() {
		byte[] raw = Arrays.copyOf(HandedGameTest.amx(), 68);
		ctrmap.util.LittleEndian.putI32(raw, 0, 65);
		ctrmap.util.LittleEndian.putI32(raw, 20, 64);
		ctrmap.util.LittleEndian.putI32(raw, 24, 64);
		raw[60] = (byte) 0x8B;
		raw[61] = raw[62] = raw[63] = (byte) 0x80;
		GFLPawnScript script = new GFLPawnScript(raw);
		script.decompressThis();
		check(Arrays.equals(raw, script.getScriptBytes()), "An untouched script changed after inspection");
		script.data.get(0).cellValue = 42;
		GFLPawnScript changed = new GFLPawnScript(script.getScriptBytes());
		changed.decompressThis();
		check(changed.data.get(0).cellValue == 42, "An edited script cell failed to save");
	}

	private static void check(boolean ok, String label) {
		if (!ok) throw new AssertionError(label);
	}

	private static void archive(File romfs, ArchiveType type, byte[]... entries) throws Exception {
		File file = new File(romfs.getPath() + PROFILE.archivePath(type));
		Files.createDirectories(file.toPath().getParent());
		HandedGameTest.writeGarc(file, entries);
	}

	/** Minimal ORAS directory layout. Only the map-related archives contain game structures. */
	private static void fixture(File romfs, boolean compressed) throws Exception {
		File probe = new File(romfs, PROFILE.detectFile());
		Files.createDirectories(probe.toPath().getParent());
		HandedGameTest.writeGarc(probe, new byte[4]);
		for (ArchiveType required : WorkspaceSession.requiredArchives()) archive(romfs, required, new byte[4]);

		byte[] header = ZoneHeaderTest.header();
		byte[] script = HandedGameTest.amx();
		byte[] entities = new byte[12 + script.length];
		MapResizeTest.putI32(entities, 0, 8);
		System.arraycopy(script, 0, entities, 12, script.length);
		archive(romfs, ZONE_DATA, HandedGameTest.container("ZO", header, entities, script), header, new byte[]{'E','N'});
		archive(romfs, MAP_MATRIX, MapResizeTest.matrix(2, 1, 1, 0));

		GR region = DemoMap.create();
		byte[][] area = new byte[12][4];
		area[1] = area[11] = region.getFile(1);
		archive(romfs, AREA_DATA, HandedGameTest.container("AD", area));
		region.storeFile(6, new byte[]{7, 0, 9, 3});
		byte[] target = Files.readAllBytes(region.getOriginFile().toPath());
		// Check that opaque region bytes survive alongside known movement tuples.
		byte[] neighbor = target.clone();
		int base = MapResizeTest.i32(neighbor, 4);
		neighbor[base + Tilemap.REGION_BYTES - 1] = 0x5A;
		target[base + Tilemap.REGION_BYTES - 1] = (byte) 0xB7;
		archive(romfs, FIELD_DATA, compressed ? neighbor : LZ11.compress(neighbor),
			compressed ? LZ11.compress(target) : target);
	}

	private static WorkspaceSession open(File romfs) throws Exception {
		WorkspaceSession ws = WorkspaceSession.open(Scratch.dir("p3d_extracted"), romfs);
		ws.prepareDirectories();
		check(ws.game() == GameType.ORAS && ws.openWarnings().isEmpty(), "Recognize and open ORAS");
		List<String> broken = WorkspaceIntegrity.check(ws, true);
		check(broken.isEmpty(), "Archive links " + broken);
		return ws;
	}

	private static MapMatrix matrix(WorkspaceSession ws) throws Exception {
		Zone z = new Zone(new ZO(ws.getWorkspaceFile(ZONE_DATA, 0), ws), ws.game());
		check(Arrays.equals(z.header.assembleData(), ZoneHeaderTest.header()), "Preserve zone header flags");
		z.header.fetchArchives(ws);
		MapMatrix mm = new MapMatrix(z.header.mapmatrix, ws);
		check(mm.width == 2 && mm.height == 1 && mm.ids.get(0, 0) == 1 && mm.ids.get(1, 0) == 0, "Matrix order");
		return mm;
	}

	private static void edit(MapMatrix mm) throws Exception {
		EditorTileset palette = new EditorTileset(ResourceAccess.getStream("OrasTileset.mets"));
		if (GraphicsEnvironment.isHeadless()) {
			GR gr = mm.regions.get(0, 0);
			Tilemap tm = new Tilemap(gr, palette);
			tm.setTileData(X, Y, WATER);
			gr.storeFile(0, tm.assembleTilemap());
			return;
		}
		SwingUtilities.invokeAndWait(() -> {
			ToolSelection tools = new ToolSelection();
			UndoHistory history = new UndoHistory(Collections::emptyList, Collections::emptyList);
			TileMapPanel panel = new TileMapPanel(new LoadedZone(), tools, new RecordingScene(),
				new JScrollPane(), new CollEditPanel(tools, history), palette);
			panel.loadMatrix(mm, null, null, null);
			check(panel.loaded && panel.width == 80 && panel.height == 40, "Load both cells");
			Tilemap region = panel.getRegionForTile(X, Y);
			region.setTileData(X, Y, WATER);
			panel.scaleImage(1);
			check(panel.tilemapScaledImage.getRGB(10 * X, 10 * Y) == palette.colorOf(0x06001A3D).getRGB(),
				"ORAS water color");
			check(panel.saveTileMap(false) && !region.modified, "Save modified region");
		});
	}

	/** Simulate opening the same cold region in the browser preview and the editor. */
	private static void parallelExtraction(WorkspaceSession ws, byte[] expected) throws Exception {
		ExecutorService readers = Executors.newFixedThreadPool(4);
		try {
			CyclicBarrier ready = new CyclicBarrier(4);
			List<Future<byte[]>> results = new java.util.ArrayList<>();
			for (int i = 0; i < 4; i++) {
				results.add(readers.submit(() -> {
					ready.await(10, TimeUnit.SECONDS);
					return Files.readAllBytes(ws.getWorkspaceFile(FIELD_DATA, 1).toPath());
				}));
			}
			for (Future<byte[]> result : results) {
				check(Arrays.equals(expected, result.get(15, TimeUnit.SECONDS)), "Concurrent extraction lost data");
			}
			check(ws.persistPaths().isEmpty(), "Opening a preview staged edits");
		} finally {
			readers.shutdownNow();
		}
	}

	private static void roundTrip(boolean compressed) throws Exception {
		File romfs = Scratch.dir("p3d_romfs");
		fixture(romfs, compressed);
		WorkspaceSession ws = open(romfs);
		check(ws.snapshotOriginals().failure == null, "Back up archives");
		EnumMap<ArchiveType, byte[]> before = new EnumMap<>(ArchiveType.class);
		for (ArchiveType t : WorkspaceSession.requiredArchives()) {
			before.put(t, Files.readAllBytes(ws.archiveFile(t).toPath()));
		}
		GARC source = ws.getArchive(FIELD_DATA);
		byte[] neighbor = source.getStoredEntry(0);
		byte[] expected = source.getDecompressedEntry(1);
		parallelExtraction(ws, expected);
		int offset = MapResizeTest.i32(expected, 4) + 4 + (Y * 40 + X) * 4;
		check(!Arrays.equals(WATER, Arrays.copyOfRange(expected, offset, offset + 4)), "Distinct brush");
		System.arraycopy(WATER, 0, expected, offset, WATER.length);
		edit(matrix(ws));
		check(ws.isEdit(ws.getWorkspaceFile(FIELD_DATA, 1)) && ws.persistPaths().size() == 1,
			"Only the target region may be staged " + ws.persistPaths());
		check(Arrays.equals(before.get(FIELD_DATA), Files.readAllBytes(ws.archiveFile(FIELD_DATA).toPath())),
			"Saving must leave the archive untouched until packing");
		List<String> warnings = ws.packArchives((percent, description) -> {});
		check(warnings.isEmpty(), "Packing warnings " + warnings);
		// Reopen from disk into a different, empty workspace. Reading the original staging area
		// would let a failed pack appear to succeed.
		WorkspaceSession fresh = open(romfs);
		GARC packed = fresh.getArchive(FIELD_DATA);
		check(packed.length == 2 && packed.isEntryCompressed(1) == compressed, "Compression and entry count");
		check(Arrays.equals(neighbor, packed.getStoredEntry(0)), "Neighbor stored bytes changed");
		check(Arrays.equals(expected, packed.getDecompressedEntry(1)), "Unexpected changes outside one tile");
		check(Arrays.equals(WATER, new Tilemap(matrix(fresh).regions.get(0, 0)).getTileData(X, Y)), "Tile reopen");
		for (ArchiveType t : before.keySet()) {
			if (t != FIELD_DATA) {
				check(Arrays.equals(before.get(t), Files.readAllBytes(fresh.archiveFile(t).toPath())), "Changed " + t);
			}
		}
		check(Arrays.equals(before.get(FIELD_DATA), Files.readAllBytes(new File(ws.originalSnapshotDir().getPath()
			+ PROFILE.archivePath(FIELD_DATA)).toPath())), "Original backup changed");
		System.out.println("PASS " + (compressed ? "LZ11" : "raw") + " save, pack, fresh reopen and byte isolation");
	}
}
