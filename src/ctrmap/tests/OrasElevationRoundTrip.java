package ctrmap.tests;

import ctrmap.ElevationEdit;
import ctrmap.GeometryForker;
import ctrmap.LoadedZone;
import ctrmap.MapLayout;
import ctrmap.MapPainter;
import ctrmap.NewMapWizard;
import ctrmap.Workspace;
import ctrmap.WorkspaceSession;
import ctrmap.ZoneAppender;
import ctrmap.formats.containers.ContainerBytes;
import ctrmap.formats.containers.ZO;
import ctrmap.formats.garc.GARC;
import ctrmap.formats.gfcollision.GfColl;
import ctrmap.formats.h3d.BchMapModel;
import ctrmap.formats.h3d.RegionFactory;
import ctrmap.formats.tilemap.PaintedHeights;
import ctrmap.formats.tilemap.TilePalette;
import ctrmap.formats.zone.Zone;
import ctrmap.gamedef.ArchiveType;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;

import static ctrmap.formats.containers.ContainerBytes.subfile;
import static ctrmap.gamedef.ArchiveType.FIELD_DATA;
import static ctrmap.gamedef.ArchiveType.ZONE_DATA;
import static ctrmap.tests.OrasLayoutRoundTrip.matchesPreview;

/** Optional ORAS integration test. The input is read only to populate a disposable game copy. */
public final class OrasElevationRoundTrip {
    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }

    private static void open(File game, File work) throws Exception {
        Workspace.reset();
        WorkspaceSession ws = WorkspaceSession.open(work, game);
        ws.prepareDirectories();
        Workspace.install(ws);
        check(ws.openWarnings().isEmpty(), "Workspace warnings " + ws.openWarnings());
        check(ws.snapshotOriginals().failure == null, "Unable to snapshot game files");
    }

    private static LoadedZone load(int id) throws Exception {
        WorkspaceSession ws = Workspace.session();
        LoadedZone loaded = new LoadedZone();
        loaded.open(id, new Zone(new ZO(ws.getWorkspaceFile(ZONE_DATA, id), ws), ws.game()));
        return loaded;
    }

    private static void pack() throws Exception {
        List<String> warnings = Workspace.packArchives((percent, description) -> { });
        check(warnings.isEmpty(), "Pack warnings " + warnings);
    }

    private static void edit(int zone, boolean blank) throws Exception {
        LoadedZone loaded = load(zone);
        int[][] cells = ElevationEdit.cells(loaded);
        check(cells.length == 4, "Missing cells in Meteor Falls");
        ElevationEdit patch = new ElevationEdit(loaded, cells[3]);
        check(patch.x == 1 && patch.y == 1, "Expected lower right cell");
        MapLayout design = patch.layout();
        GARC field = Workspace.getArchive(FIELD_DATA);
        byte[] original = field.getDecompressedEntry(patch.region);
        byte[][] others = new byte[3][];
        for (int i = 0; i < others.length; i++) others[i] = field.getStoredEntry(cells[i][0]);
        List<String> staged = new ArrayList<>(Workspace.persistPaths());
        check(Arrays.equals(patch.preview(design, new LinkedHashMap<>()).model, subfile(original, 1)),
                "Previewing unchanged ground rebuilt the geometry");
        if (blank) {
            design.level[34][34] = 3;
            design.ground[12][14] = TilePalette.WATER;
        } else {
            design.level[34][34]++;
        }
        RegionFactory.BlankContent preview = patch.preview(design, new LinkedHashMap<>());
        check(Workspace.persistPaths().equals(staged), "Preview staged changes");
        check(new BchMapModel(preview.model).validate().isEmpty(), "Invalid preview geometry");
        check(!Arrays.equals(preview.model, subfile(original, 1)), "No geometry changed");
        if (!blank) check(Arrays.equals(preview.tilemap, subfile(original, 0)), "Changed movement on a height edit");
        OrasLayoutRoundTrip.Host host = new OrasLayoutRoundTrip.Host();
        patch.compile(design, host);
        check(host.packed, "No pack request");
        GARC packed = new GARC(field.file);
        for (int i = 0; i < others.length; i++)
            check(Arrays.equals(others[i], packed.getStoredEntry(cells[i][0])), "Changed other cell " + i);
        byte[] after = packed.getDecompressedEntry(patch.region);
        matchesPreview(preview.model, subfile(after, 1), "model");
        matchesPreview(preview.collision, subfile(after, 2), "collision");
        matchesPreview(preview.tilemap, subfile(after, 0), "movement");
        for (int i = 3; i < ContainerBytes.count(original); i++)
            check(Arrays.equals(subfile(original, i), subfile(after, i)), "Changed other layer " + i);
        float[][] y = PaintedHeights.sampleBaseY(subfile(after, 2));
        check(y[34][34] == patch.groundY(34, 34) + (blank ? 54 : 18), "Wrong packed floor height");
        try {
            patch.compile(design, new OrasLayoutRoundTrip.Host());
            throw new AssertionError("A stale patch overwrote the new terrain");
        } catch (IllegalStateException expected) {
            check(expected.getMessage().contains("changed"), "Unexpected stale patch error");
        }
        if (blank) {
            check(y[12][14] == -7, "Water height");
            ElevationEdit second = new ElevationEdit(load(zone), cells[3]);
            MapLayout again = second.layout();
            check(again.level[34][34] == 3, "Reopened level");
            again.level[34][34] = 0;
            again.level[12][14] = 1;
            byte[] coll = second.preview(again, new LinkedHashMap<>()).collision;
            check(PaintedHeights.sampleBaseY(coll)[12][14] == 11, "Water sank twice");
            for (float[] tri : new GfColl(coll).uniqueTris)
                check(tri[1] < 54 || tri[4] < 54 || tri[7] < 54, "Old plateau still floats above lowered ground");
        }
        System.out.println("PASS elevation in map " + zone + ", cell 1, 1, region " + patch.region);
    }

    private static void door(int zone) throws Exception {
        LoadedZone loaded = load(zone);
        int region = MapPainter.firstRegionCell(loaded)[0];
        MapLayout plan = new MapLayout();
        plan.ground[21][20] = TilePalette.ROCK;
        OrasLayoutRoundTrip.Host host = new OrasLayoutRoundTrip.Host();
        try {
            MapPainter.compileLayout(loaded, zone, region, plan.ground, plan.level, plan.objects, host);
            throw new AssertionError("Blocked door approach was allowed");
        } catch (IllegalStateException expected) {
            check(!host.packed && expected.getMessage().contains("south"), "Unexpected door refusal " + expected);
        }
        plan.ground[21][20] = TilePalette.GRASS;
        plan.level[20][20] = plan.level[21][20] = 2;
        MapPainter.compileLayout(loaded, zone, region, plan.ground, plan.level, plan.objects, host);
        check(host.packed, "No door pack");
        byte[] tiles = subfile(Workspace.getArchive(FIELD_DATA).getDecompressedEntry(region), 0);
        int at = 4 + (20 * 40 + 20) * 4;
        for (int i = 0; i < 4; i++) check(tiles[at + i] == (byte) TilePalette.DOOR.tuple[i], "Lost blocked door");
        check((tiles[at + 160] & 1) == 0, "Blocked approach");
        byte[] events = subfile(Workspace.getArchive(ZONE_DATA).getDecompressedEntry(zone), 1);
        ctrmap.formats.zone.ZoneEntities.Warp w = new ctrmap.formats.zone.ZoneEntities(events).warps.get(0);
        check(w.z == 36 && w.targetZone == 73, "Lost warp height or destination");
        System.out.println("PASS exterior door, walkable approach and height after layout replacement");
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 1 || args.length > 2)
            throw new IllegalArgumentException("Usage: OrasElevationRoundTrip <RomFS> [code.bin]");
        File game = OrasLayoutRoundTrip.copyGame(new File(args[0]), ArchiveType.STORYTEXT);
        File first = Scratch.dir("elevation-append-");
        try {
            open(game, first);
            int blank;
            if (args.length == 2) {
                byte[] code = Files.readAllBytes(new File(args[1]).toPath());
                blank = -1;
                for (int i = 0; i < 2; i++) {
                    NewMapWizard.Options options = new NewMapWizard.Options(73, "Elevation test " + i);
                    options.width = options.height = 2;
                    options.link = i == 1;
                    options.sourceWarp = 0;
                    NewMapWizard.Result added = NewMapWizard.create(Workspace.session(), options, code);
                    pack();
                    NewMapWizard.verifyPacked(Workspace.session(), options, added);
                    blank = added.zone;
                }
            } else {
                blank = ZoneAppender.appendZones(2, 73, true).firstNewZone + 1;
                pack();
            }
            check(blank > 536, "Expected a new map beyond the retail zone table");
            Workspace.reset();
            Scratch.deleteTree(first);
            open(game, Scratch.dir("elevation-blank-"));
            if (args.length == 1) {
                GeometryForker.blankCanvas(blank, -1);
                pack();
            }
            edit(blank, true);
            edit(73, false);
            if (args.length == 2) door(blank);
        } finally {
            Workspace.reset();
        }
    }
}
