package ctrmap.tests;

import ctrmap.LoadedZone;
import ctrmap.MapPainter;
import ctrmap.Workspace;
import ctrmap.WorkspaceSession;
import ctrmap.formats.containers.ZO;
import ctrmap.formats.gfcollision.GfColl;
import ctrmap.formats.h3d.BuildingCatalog;
import ctrmap.formats.mapmatrix.MapMatrix;
import ctrmap.formats.tilemap.PaintedHeights;
import ctrmap.formats.tilemap.TilePalette;
import ctrmap.formats.zone.Zone;
import ctrmap.gamedef.ArchiveType;
import ctrmap.gamedef.GameType;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** The full-cell compiler must refuse a stale or ambiguous target before it asks to fork or packs. */
public final class LayoutCompilerTest {
	private static final int N = MapPainter.DIM;
	private static final List<MapPainter.Placed> EMPTY = Collections.emptyList();
	private static final MapPainter.Host NO_PROMPTS = (MapPainter.Host) Proxy.newProxyInstance(
			MapPainter.Host.class.getClassLoader(), new Class<?>[]{MapPainter.Host.class},
			(proxy, method, args) -> { throw new AssertionError("Unexpected request to " + method.getName()); });

	private interface Attempt {
		void run() throws Exception;
	}

	private static void refused(String reason, Attempt attempt) throws Exception {
		try {
			attempt.run();
			throw new AssertionError("Expected refusal mentioning " + reason);
		} catch (IllegalStateException | IllegalArgumentException expected) {
			if (expected.getMessage() == null || !expected.getMessage().contains(reason)) {
				throw new AssertionError("Expected refusal mentioning " + reason, expected);
			}
		}
		if (!Workspace.persistPaths().isEmpty()) {
			throw new AssertionError("A refusal staged changes " + Workspace.persistPaths());
		}
	}

	private static LoadedZone open(byte[]... matrices) throws Exception {
		byte[] zone = MapResizeTest.zoneWith(0, EditorBench.emptyEntities().assembleData());
		byte[] region = Files.readAllBytes(DemoMap.create().getOriginFile().toPath());
		byte[][] zones = new byte[matrices.length][];
		int[] maps = new int[matrices.length];
		for (int i = 0; i < zones.length; i++) {
			zones[i] = i == 0 ? zone : MapResizeTest.zone(i);
			maps[i] = i;
		}
		WorkspaceSession ws = MapResizeTest.game("layout", zones, maps, matrices, region, region);
		LoadedZone loaded = new LoadedZone();
		loaded.open(0, new Zone(new ZO(ws.getWorkspaceFile(ArchiveType.ZONE_DATA, 0), ws), ws.game()));
		return loaded;
	}

	private static void sharedCells() throws Exception {
		byte[] matrix = MapResizeTest.lodMatrix(2, 1, new float[0][]);
		MapMatrix.Grid cells = MapMatrix.Grid.of(matrix);
		for (int q = 0; q < 32; q++) {
			MapResizeTest.putU16(matrix, cells.zoneLayerOffset() + 2 * q, q % 8 < 4 ? 1 : 0);
		}
		LoadedZone split = open(matrix);
		if (!Arrays.equals(MapPainter.firstRegionCell(split), new int[]{11, 1, 0})) {
			throw new AssertionError("The header points at the neighbour. Its region is not the compile destination.");
		}
	}

	/** The old terrain, clipped to x=252, cannot reach the next centre at x=261. */
	private static void raisedTileBesideLongTriangle() {
		byte[] coll = GfColl.build(Arrays.asList(
				new float[]{-360, 0, 360, 252, 0, 252, -360, 0, -360},
				new float[]{252, 18, 252, 252, 18, 270, 270, 18, 252},
				new float[]{270, 18, 252, 252, 18, 270, 270, 18, 270}), null);
		if (PaintedHeights.sampleBaseY(coll)[34][34] != 18) {
			throw new AssertionError("An adjacent floor hid the edited tile");
		}
	}

	public static void main(String[] args) throws Exception {
		Workspace.reset();
		try {
			raisedTileBesideLongTriangle();
			TilePalette[][] grid = DemoMap.layout();
			int[][] levels = new int[N][N];
			refused("40 × 40", () -> MapPainter.buildLayout(null, grid, new int[N - 1][N], EMPTY, null));
			levels[3] = new int[N - 1];
			refused("row 3", () -> MapPainter.buildLayout(null, grid, levels, EMPTY, null));
			levels[3] = new int[N];
			levels[2][4] = 7;
			refused("(4, 2)", () -> MapPainter.buildLayout(null, grid, levels, EMPTY, null));
			levels[2][4] = 0;
			BuildingCatalog.Entry twoWide = new BuildingCatalog.Entry();
			twoWide.tx1 = 1;
			MapPainter.Placed overEdge = new MapPainter.Placed(twoWide, N - 1, 0);
			refused("outside", () -> MapPainter.buildLayout(null, grid, levels,
					Collections.singletonList(overEdge), null));
			refused("BCH", () -> MapPainter.buildLayout(new byte[0], grid, levels, EMPTY, null));
			TilePalette[][] blocked = new TilePalette[N][N];
			for (TilePalette[] row : blocked) Arrays.fill(row, TilePalette.ROCK);
			refused("no floor", () -> MapPainter.buildLayout(null, blocked, levels, EMPTY, null));

			LoadedZone loaded = open(MapResizeTest.matrix(2, 1, 1, 0));
			refused("no longer open", () -> MapPainter.compileLayout(loaded, 1, 1, grid, levels, EMPTY, NO_PROMPTS));
			refused("active cell", () -> MapPainter.compileLayout(loaded, 0, 0, grid, levels, EMPTY, NO_PROMPTS));
			refused("active cell", () -> MapPainter.compileLayout(loaded, 0, -1, grid, levels, EMPTY, NO_PROMPTS));
			refused("40 × 40", () -> MapPainter.compileLayout(loaded, 0, 1, grid, null, EMPTY, NO_PROMPTS));
			// The selected synthetic region deliberately holds an empty BCH. No eligible
			// model must never lead to a success report or a workspace pack.
			refused("No editable", () -> MapPainter.compileLayout(loaded, 0, 1, grid, levels, EMPTY, NO_PROMPTS));
			loaded.open().header.mapmatrixID = 1;
			refused("map changed", () -> MapPainter.compileLayout(loaded, 0, 1, grid, levels, EMPTY, NO_PROMPTS));
			LoadedZone repeated = open(MapResizeTest.matrix(2, 1, 0, 0));
			refused("2 map cells", () -> MapPainter.compileLayout(repeated, 0, 0, grid, levels, EMPTY, NO_PROMPTS));
			LoadedZone alias = open(MapResizeTest.matrix(1), MapResizeTest.matrix(2, 1, 0, 1));
			refused("also used by map matrix 1", () -> MapPainter.compileLayout(alias, 0, 1, grid, levels, EMPTY, NO_PROMPTS));
			sharedCells();
			LoadedZone empty = open(MapResizeTest.matrix(0xFFFF));
			refused("active cell", () -> MapPainter.compileLayout(empty, 0, 0, grid, levels, EMPTY, NO_PROMPTS));
			Workspace.install(Workspace.session().readOnly());
			refused("read-only", () -> MapPainter.compileLayout(empty, 0, 0, grid, levels, EMPTY, NO_PROMPTS));
			Sessions.bare(Scratch.dir("layout-xy"), Scratch.dir("game-xy"), GameType.XY);
			refused("Omega Ruby", () -> MapPainter.compileLayout(empty, 0, 0, grid, levels, EMPTY, NO_PROMPTS));
			System.out.println("PASS layout dimensions, elevations, objects, zone identity, region isolation and refusal before writes");
		} finally {
			Workspace.reset();
		}
	}
}
