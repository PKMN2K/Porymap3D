package ctrmap.tests;

import ctrmap.AreaForker;
import ctrmap.LoadedZone;
import ctrmap.MapLayout;
import ctrmap.MapPainter;
import ctrmap.Workspace;
import ctrmap.WorkspaceSession;
import ctrmap.formats.containers.ContainerBytes;
import ctrmap.formats.containers.ZO;
import ctrmap.formats.garc.GARC;
import ctrmap.formats.gfcollision.GfColl;
import ctrmap.formats.h3d.BchMapModel;
import ctrmap.formats.h3d.BuildingCatalog;
import ctrmap.formats.h3d.RegionFactory;
import ctrmap.formats.mapmatrix.MapMatrix;
import ctrmap.formats.tilemap.PaintedGeometry;
import ctrmap.formats.tilemap.PaintedHeights;
import ctrmap.formats.tilemap.TilePalette;
import ctrmap.formats.zone.Zone;
import ctrmap.gamedef.ArchiveType;
import ctrmap.gamedef.GameProfile;
import ctrmap.gamedef.GameType;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;

import static ctrmap.gamedef.ArchiveType.FIELD_DATA;
import static ctrmap.gamedef.ArchiveType.MAP_MATRIX;
import static ctrmap.gamedef.ArchiveType.ZONE_DATA;

/**
 * Optional integration test. Run with a pristine extracted ORAS RomFS and a zone number,
 * optionally followed by --objects. Only scratch copies are ever opened as a workspace.
 * All assertions after packing read a new session with an empty extraction directory.
 */
public final class OrasLayoutRoundTrip {
    private static final int SIZE = PaintedGeometry.DIM;
    private static final GameProfile ORAS = GameProfile.of(GameType.ORAS);

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    static File copyGame(File source, ArchiveType... extra) throws IOException {
        check(GameProfile.detect(source) == ORAS, "Expected an extracted ORAS RomFS");
        File game = Scratch.dir("layout-romfs-");
        List<String> files = new ArrayList<>();
        files.add(ORAS.detectFile());
        for (ArchiveType type : WorkspaceSession.requiredArchives()) files.add(ORAS.archivePath(type));
        for (ArchiveType type : extra) if (!files.contains(ORAS.archivePath(type))) files.add(ORAS.archivePath(type));
        for (String path : files) {
            File destination = new File(game, path);
            Files.createDirectories(destination.getParentFile().toPath());
            Files.copy(new File(source, path).toPath(), destination.toPath());
        }
        return game;
    }

    private static LoadedZone open(File game, int zone) throws Exception {
        Workspace.reset();
        WorkspaceSession ws = WorkspaceSession.open(Scratch.dir("layout-edits-"), game);
        ws.prepareDirectories();
        Workspace.install(ws);
        check(ws.game() == GameType.ORAS && ws.openWarnings().isEmpty(), "Game warnings " + ws.openWarnings());
        LoadedZone loaded = new LoadedZone();
        loaded.open(zone, new Zone(new ZO(ws.getWorkspaceFile(ZONE_DATA, zone), ws), ws.game()));
        return loaded;
    }

    private static MapMatrix.Grid matrix(LoadedZone loaded) {
        return MapMatrix.Grid.of(Workspace.getArchive(MAP_MATRIX).getDecompressedEntry(loaded.open().header.mapmatrixID));
    }

    static final class Host implements MapPainter.Host {
        boolean packed;
        @Override public AreaForker.ForkResult ownArea(LoadedZone loaded, int zone, String why) {
            try {
                return AreaForker.forkIfShared(zone);
            } catch (IOException problem) {
                throw new UncheckedIOException(problem);
            }
        }
        @Override public MapPainter.DoorWiring doorWiring(int count) { return MapPainter.DoorWiring.SKIP; }
        @Override public boolean transplantSignRoutine(int count) { return false; }
        @Override public MapPainter.SignText signText(MapPainter.Placed sign) { return null; }
        @Override public void slotTaken(int slot) { throw new AssertionError("An unexpected interior was added"); }
        @Override public void tell(String message, String title) { System.out.println(message); }
        @Override public void error(String message, String title) { throw new AssertionError(message); }
        @Override public void pack(int zone, String report) {
            check(!packed, "Unexpected second pack");
            try {
                List<String> warnings = Workspace.packArchives((percent, description) -> { });
                check(warnings.isEmpty(), "Pack warnings " + warnings);
                packed = true;
            } catch (IOException problem) {
                throw new UncheckedIOException(problem);
            }
        }
    }

    private static MapPainter.Placed place(String name, int x, int y) {
        for (BuildingCatalog.Entry entry : BuildingCatalog.entries()) {
            if (name.equals(entry.name)) return new MapPainter.Placed(entry, x, y, "Roadside tree".equals(name));
        }
        throw new AssertionError("Missing object " + name);
    }

    static void matchesPreview(byte[] preview, byte[] packed, String kind) {
        // The native GR writer aligns subfiles to 128 bytes with zero padding.
        int length = (preview.length + 127) / 128 * 128;
        check(Arrays.equals(Arrays.copyOf(preview, length), packed), "Preview and packed " + kind + " differ");
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 1 || args.length > 3 || args.length == 3 && !"--objects".equals(args[2]))
            throw new IllegalArgumentException("Usage: OrasLayoutRoundTrip <RomFS> [zone [--objects]]");
        File game = copyGame(new File(args[0]));
        int zone = args.length >= 2 ? Integer.parseInt(args[1]) : 15;
        LoadedZone opened = open(game, zone);
        check(Workspace.session().snapshotOriginals().failure == null, "Snapshot failed");
        MapMatrix.Grid matrix = matrix(opened);
        int[] target = MapPainter.firstRegionCell(opened);
        check(target != null, "No region");
        GARC field = Workspace.getArchive(FIELD_DATA);
        byte[] original = field.getDecompressedEntry(target[0]);
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[][] before = new byte[field.length][];
        for (int i = 0; i < before.length; i++) before[i] = digest.digest(field.getStoredEntry(i));
        MapLayout design = new MapLayout();
        TilePalette[][] grid = design.ground;
        int[][] levels = design.level;
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                if (x >= 3 && x <= 11 && y >= 4 && y <= 10) levels[y][x] = 1;
                if (x >= 16 && x <= 21 && y >= 4 && y <= 9) grid[y][x] = TilePalette.TALL_GRASS;
                if (x >= 26 && x <= 33) grid[y][x] = TilePalette.SAND;
                if (x >= 28 && x <= 31) grid[y][x] = TilePalette.WATER;
                if (y == 18 || y == 19) grid[y][x] = x >= 27 && x <= 32 ? TilePalette.WALKWAY : TilePalette.PATH;
            }
        }
        grid[10][7] = TilePalette.STAIRS_Z;
        grid[14][2] = TilePalette.ROCK;
        if (args.length == 3) {
            design.objects.add(place("Roadside tree", 5, 22));
            design.objects.add(place("Oldale-style house", 12, 25));
        }
        File layout = Scratch.file("terrain.p3l");
        design.write(layout.toPath());
        MapLayout reloaded = MapLayout.read(layout.toPath());
        check(Arrays.equals(design.encode(), reloaded.encode()), "The saved design changed");
        List<MapPainter.Placed> objects = reloaded.objects;
        grid = reloaded.ground;
        levels = reloaded.level;
        RegionFactory.BlankContent preview = MapPainter.buildLayout(ContainerBytes.subfile(original, 1),
                grid, levels, objects, new LinkedHashMap<>());
        check(Workspace.persistPaths().isEmpty(), "Previewing a layout staged a write");

        Host host = new Host();
        try {
            MapPainter.compileLayout(opened, zone, target[0] + 1, grid, levels, objects, host);
            throw new AssertionError("A stale target region was accepted");
        } catch (IllegalStateException | IllegalArgumentException expected) {
            check(!host.packed && Workspace.persistPaths().isEmpty(), "A stale target staged a write");
        }
        String report = MapPainter.compileLayout(opened, zone, target[0], grid, levels, objects, host);
        check(host.packed, "The compiler never requested packing");
        System.out.println(report);

        LoadedZone fresh = open(game, zone);
        GARC packed = Workspace.getArchive(FIELD_DATA);
        int[] result = MapPainter.firstRegionCell(fresh);
        check(result != null && result[1] == target[1] && result[2] == target[2], "Wrong output cell");
        MapMatrix.Grid after = matrix(fresh);
        check(after.width == matrix.width && after.height == matrix.height, "Map dimensions changed");
        int neighbors = 0;
        for (int i = 0; i < before.length; i++) {
            if (i == result[0]) continue;
            check(Arrays.equals(before[i], digest.digest(packed.getStoredEntry(i))), "Changed other region " + i);
        }
        for (int i = 0; i < matrix.cells(); i++) {
            int source = matrix.id(i), destination = after.id(i);
            if (source == target[0]) continue;
            if (source == 0xffff) {
                check(destination == 0xffff, "Empty cell changed");
            } else {
                check(Arrays.equals(packed.getDecompressedEntry(source), packed.getDecompressedEntry(destination)),
                        "Neighbor cell " + i + " changed during the fork");
                neighbors++;
            }
        }
        byte[] compiled = packed.getDecompressedEntry(result[0]);
        byte[] movement = ContainerBytes.subfile(compiled, 0);
        byte[] model = ContainerBytes.subfile(compiled, 1);
        byte[] collision = ContainerBytes.subfile(compiled, 2);
        matchesPreview(preview.tilemap, movement, "movement");
        matchesPreview(preview.model, model, "BCH model");
        matchesPreview(preview.collision, collision, "collision");
        matchesPreview(preview.tallGrass, ContainerBytes.subfile(compiled, 5), "tall grass");
        check(ctrmap.formats.h3d.BchSections.hasMagic(preview.tallGrass), "Missing grass layer");
        int parts = ContainerBytes.count(original);
        check(parts == ContainerBytes.count(compiled), "Region subfile count changed");
        // Secondary movement and collision layers must be cleared in a full replacement.
        int extraFloors = parts >= 11 ? 2 : parts >= 9 ? 1 : 0;
        for (int i = 0; i < extraFloors; i++) {
            matchesPreview(RegionFactory.voidTilemap(), ContainerBytes.subfile(compiled, 7 + i), "upper movement");
            matchesPreview(RegionFactory.emptyCollision(), ContainerBytes.subfile(compiled, 7 + extraFloors + i), "upper collision");
        }
        for (int i = 4; i < parts; i++) {
            if (i == 5 || i >= 7 && i < 7 + extraFloors * 2) continue;
            check(Arrays.equals(ContainerBytes.subfile(original, i), ContainerBytes.subfile(compiled, i)),
                    "Changed unrelated subfile " + i);
        }
        check(!Arrays.equals(model, ContainerBytes.subfile(original, 1)), "No change in 3D model");
        check(!Arrays.equals(collision, ContainerBytes.subfile(original, 2)), "No change in collision");
        BchMapModel bch = new BchMapModel(model);
        List<String> errors = bch.validate();
        check(errors.isEmpty(), "Invalid map geometry " + errors);
        int triangles = 0;
        for (int mesh = 0; mesh < bch.meshCount; mesh++) {
            int[] indices = bch.getTriangles(mesh);
            if (indices != null) triangles += indices.length / 3;
        }
        check(triangles >= SIZE * SIZE * 2, "Missing terrain triangles " + triangles);
        check(GfColl.isColl(collision), "Expected native collision");
        float[][] floors = PaintedHeights.sampleBaseY(collision);
        check(floors[6][5] == 18 && floors[10][7] == 9 && floors[11][7] == 0, "Plateau and stair height");
        check(floors[22][30] == -7 && floors[18][30] == 0, "Sunken water and boardwalk height");
        check(Float.isNaN(floors[14][2]), "Blocked rock has a walkable floor");
        int altered = 0;
        for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) {
            int offset = 4 + 4 * (y * SIZE + x);
            boolean same = true;
            for (int i = 0; i < 4; i++) same &= movement[offset + i] == (byte) grid[y][x].tuple[i];
            if (!same) {
                boolean inObject = false;
                for (MapPainter.Placed p : objects) inObject |= p.contains(x, y);
                check(inObject, "Wrong movement at " + x + ", " + y);
                altered++;
            }
        }
        check(objects.isEmpty() || altered > 0, "Missing blocking footprint");
        System.out.println("PASS zone " + zone + ", region " + target[0] + " -> " + result[0]
                + ", " + neighbors + " neighboring cells, " + triangles + " visual triangles, "
                + new GfColl(collision).uniqueTris.size() + " collision triangles, " + altered + " object tiles");
    }
}
