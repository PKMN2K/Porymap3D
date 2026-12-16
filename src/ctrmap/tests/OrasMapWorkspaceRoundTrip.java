package ctrmap.tests;

import ctrmap.AreaForker;
import ctrmap.MasterTable;
import ctrmap.NewMapWizard;
import ctrmap.ScriptFlags;
import ctrmap.Workspace;
import ctrmap.WorkspaceSession;
import ctrmap.ZoneResource;
import ctrmap.formats.codepatch.Ips;
import ctrmap.formats.codepatch.ZoneLimitPatch;
import ctrmap.formats.containers.ZO;
import ctrmap.formats.encounters.EnPack;
import ctrmap.formats.garc.GARC;
import ctrmap.formats.scripts.EventSequence;
import ctrmap.formats.scripts.EventSequence.Op;
import ctrmap.formats.scripts.EventSequence.Step;
import ctrmap.formats.scripts.MsgWrapperInjector;
import ctrmap.formats.scripts.NpcTemplates;
import ctrmap.formats.text.GFMessageFile;
import ctrmap.formats.text.LocationNames;
import ctrmap.formats.zone.Zone;
import ctrmap.formats.zone.ZoneEntities.NPC;
import ctrmap.formats.zone.ZoneEntities.Warp;
import ctrmap.gamedef.ArchiveType;
import ctrmap.gamedef.GameProfile;
import ctrmap.gamedef.GameType;
import ctrmap.humaninterface.MapEventOps;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static ctrmap.gamedef.ArchiveType.STORYTEXT;
import static ctrmap.gamedef.ArchiveType.ZONE_DATA;

/**
 * Optional retail test. Pass an extracted, unmodified Omega Ruby RomFS and its decompressed
 * code.bin. Only a temporary copy becomes a workspace. No game or patch is exported.
 */
public final class OrasMapWorkspaceRoundTrip {
    private static final int TOWN = 6;
    private static final int NEW = ZoneLimitPatch.BASE_ZONES;
    private static final int FIELD = ZoneLimitPatch.masterIndex(1);
    private static final GameProfile ORAS = GameProfile.of(GameType.ORAS);

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static File copyGame(File source) throws IOException {
        check(GameProfile.detect(source) == ORAS, "Expected an extracted ORAS RomFS");
        File game = Scratch.dir("maps-romfs-");
        Set<String> paths = new LinkedHashSet<>();
        paths.add(ORAS.detectFile());
        paths.add(ORAS.archivePath(STORYTEXT));
        for (ArchiveType type : WorkspaceSession.requiredArchives()) paths.add(ORAS.archivePath(type));
        for (String path : paths) {
            File dest = new File(game, path);
            Files.createDirectories(dest.getParentFile().toPath());
            Files.copy(new File(source, path).toPath(), dest.toPath());
        }
        return game;
    }

    private static WorkspaceSession open(File game) throws Exception {
        Workspace.reset();
        WorkspaceSession ws = WorkspaceSession.open(Scratch.dir("maps-edits-"), game);
        ws.prepareDirectories();
        Workspace.install(ws);
        check(ws.game() == GameType.ORAS && ws.openWarnings().isEmpty(), "Game warnings " + ws.openWarnings());
        return ws;
    }

    private static Zone zone(WorkspaceSession ws, int id) {
        return new Zone(new ZO(ws.getWorkspaceFile(ZONE_DATA, id), ws), ws.game());
    }

    // Each town gets the same local case number. A different command structure
    // distinguishes a private script from a shared script reading private text.
    private static List<Step> commands(int id, int flag) {
        if (id == FIELD) return Arrays.asList(Step.message("Map 540. An open field!"));
        return id == TOWN ? Arrays.asList(Step.message("Map 6. Welcome to Littleroot!")) : Arrays.asList(
                new Step(Op.IF_FLAG, flag, 1, null),
                Step.message("Map 536. Welcome back!"),
                new Step(Op.ELSE, 0, 0, null),
                Step.message("Map 536. A new town!"),
                new Step(Op.FLAG, flag, 1, null),
                new Step(Op.END, 0, 0, null));
    }

    private static int addGreeter(WorkspaceSession ws, int id, int index, int flag) throws IOException {
        Zone z = zone(ws, id);
        NPC npc = NpcTemplates.makeScriptedNpc(NpcTemplates.measuredOn(z.game()), index,
                id == TOWN ? 221 : 289, 0, id == FIELD ? 19 : 98, id == FIELD ? 21 : 173);
        npc.faceDirection = 3;
        check(MapEventOps.apply(z.entities, -1, npc) == index, "Unexpected NPC index on " + id);
        File bank = ws.getWorkspaceFile(STORYTEXT, z.header.textID);
        GFMessageFile text = new GFMessageFile(Files.readAllBytes(bank.toPath()));
        int script = EventSequence.install(z, id, npc, commands(id, flag), text,
                id == FIELD ? MsgWrapperInjector.donorFrom(ws) : null, (bankId, messages) -> {
            check(bankId == z.header.textID, "Wrote dialogue into another map");
            Files.write(bank.toPath(), messages.write());
            ws.addPersist(bank);
        });
        if (id == NEW) {
            NPC second = NpcTemplates.makeScriptedNpc(NpcTemplates.measuredOn(z.game()), index + 1,
                    221, script, 95, 173);
            second.faceDirection = 2;
            MapEventOps.apply(z.entities, -1, second);
        }
        z.store();
        return script;
    }

    private static void verify(WorkspaceSession ws, int id, int index, int script, int flag, MasterTable master) {
        Zone z = zone(ws, id);
        check(z.header.OAZoneNumber == id, "Wrong zone number for " + id);
        check(master.id(ZoneResource.TEXT, id) == z.header.textID
                && master.id(ZoneResource.MAP, id) == z.header.mapmatrixID
                && master.id(ZoneResource.AREA, id) == z.header.areadataID, "Header disagreement on " + id);
        Warp door = z.entities.warps.get(0);
        check(door.targetZone == (id == NEW ? TOWN : NEW) && door.targetWarpId == (id == FIELD ? 1 : 0),
                "Broken door on " + id);
        if (id == NEW) {
            Warp second = z.entities.warps.get(1);
            check(second.targetZone == FIELD && second.targetWarpId == 0, "Broken field entrance");
            check(z.entities.npcs.get(index + 1).script == script, "Second NPC lost its shared script");
        }
        check(z.entities.npcs.size() == index + (id == NEW ? 2 : 1), "Unexpected NPC count on " + id);
        NPC npc = z.entities.npcs.get(index);
        check(npc.uid == index && npc.model == (id == TOWN ? 221 : 289)
                && npc.xTile == (id == FIELD ? 19 : 98) && npc.yTile == (id == FIELD ? 21 : 173)
                && npc.script == script, "Wrong NPC on " + id);
        GFMessageFile bank = new GFMessageFile(ws.getArchive(STORYTEXT).getDecompressedEntry(z.header.textID));
        List<Step> actual = EventSequence.read(z.s, npc.script, bank);
        List<Step> expected = commands(id, flag);
        check(actual != null && actual.size() == expected.size(), "Wrong event shape on " + id);
        for (int i = 0; i < expected.size(); i++) {
            Step a = actual.get(i), b = expected.get(i);
            check(a.op == b.op && a.id == b.id && a.value == b.value && a.text.equals(b.text),
                    "Wrong command " + i + " on " + id);
        }
        System.out.println("Zone " + id + " case " + npc.script + " bank " + z.header.textID + " " + actual);
    }

    private static void pack(WorkspaceSession ws, NewMapWizard.Options options, NewMapWizard.Result result, byte[] code)
            throws IOException {
        List<String> warnings = ws.packArchives((percent, detail) -> { });
        check(warnings.isEmpty(), "Pack warnings " + warnings);
        NewMapWizard.verifyPacked(ws, options, result);
        byte[] master = ws.getArchive(ZONE_DATA).getDecompressedEntry(result.count);
        check(Arrays.equals(result.ips, ZoneLimitPatch.forZoneCount(result.count, code, master)), "Wrong zone limit patch");
        byte[] patch = Files.readAllBytes(NewMapWizard.patchFile(ws).toPath());
        check(Arrays.equals(Ips.apply(code, result.ips), Ips.apply(code, patch)), "Stale workspace patch");
    }

    private static void checkOtherEntries(File source, WorkspaceSession ws, ArchiveType type, int except) {
        GARC original = new GARC(new File(source, ORAS.archivePath(type)));
        GARC packed = ws.getArchive(type);
        int count = type == ZONE_DATA ? NEW : original.length;
        // The master moves when its table grows. The area table grows in its original slot.
        if (type == ZONE_DATA || type == ArchiveType.AREA_DATA) {
            int slot = type == ZONE_DATA ? NEW : AreaForker.AD_GLOBAL_TABLE;
            byte[] before = original.getDecompressedEntry(slot);
            byte[] after = packed.getDecompressedEntry(type == ZONE_DATA ? packed.length - 2 : slot);
            check(after.length > before.length && Arrays.equals(before, Arrays.copyOf(after, before.length)),
                    "Existing rows in the " + type + " table changed");
        }
        if (type == ZONE_DATA) {
            EnPack encounters = EnPack.parse(packed.getDecompressedEntry(packed.length - 1), packed.length - 2);
            check(Arrays.equals(original.getDecompressedEntry(NEW + 1), encounters.truncatedTo(NEW).bytes()),
                    "Existing wild encounters changed");
            for (int i = NEW; i < encounters.count(); i++) {
                check(encounters.blob(i).length == 0, "Unexpected wild encounters on " + i);
            }
        }
        for (int i = 0; i < count; i++) {
            if (i != except) check(Arrays.equals(original.getStoredEntry(i), packed.getStoredEntry(i)),
                    "Unexpected change in " + type + " entry " + i);
        }
    }

    public static void main(String[] args) throws Exception {
        check(args.length == 2, "Pass an extracted Omega Ruby RomFS and decompressed code.bin");
        File source = new File(args[0]);
        File game = copyGame(source);
        byte[] code = Files.readAllBytes(Paths.get(args[1]));
        WorkspaceSession ws = open(game);
        check(MasterTable.read(ws).zones() == NEW, "Expected the stock zone count");
        check(ws.snapshotOriginals().failure == null, "Snapshot failed");
        Zone town = zone(ws, TOWN);
        int flag = ScriptFlags.of(ws).suggestion();
        check(flag > 0, "Expected an unused story flag");
        int index = town.entities.npcs.size();
        NewMapWizard.Options options = new NewMapWizard.Options(TOWN, "New Littleroot");
        options.blank = false;
        options.copyEvents = true;
        options.link = true;
        options.sourceWarp = 0;
        options.targetWarp = 0;
        NewMapWizard.Result result = NewMapWizard.create(ws, options, code);
        check(result.zone == NEW, "Expected a new slot after the last retail map");
        int script = addGreeter(ws, TOWN, index, flag);
        check(addGreeter(ws, NEW, index, flag) == script, "Expected independent local case numbers");
        pack(ws, options, result, code);

        NewMapWizard.Options blank = new NewMapWizard.Options(NEW, "Open Field");
        blank.link = true;
        blank.sourceWarp = 1;
        NewMapWizard.Result field = NewMapWizard.create(ws, blank, code);
        check(field.zone == FIELD, "Second append did not advance past padding");
        int fieldScript = addGreeter(ws, FIELD, 0, flag);
        pack(ws, blank, field, code);

        ws = open(game);
        MasterTable master = MasterTable.read(ws);
        check(master.zones() == ZoneLimitPatch.masterIndexFrom(FIELD, 1), "Wrong packed zone count");
        GFMessageFile names = new GFMessageFile(ws.getArchive(ArchiveType.GAMETEXT)
                .getDecompressedEntry(LocationNames.gametextIndex(ws)));
        check(options.name.equals(names.getLine(result.nameLine)) && blank.name.equals(names.getLine(field.nameLine)),
                "Location names were not preserved");
        check(zone(ws, NEW).header.parentMap == result.nameLine && zone(ws, FIELD).header.parentMap == field.nameLine,
                "Wrong name on a reopened zone");
        for (ZoneResource res : Arrays.asList(ZoneResource.AREA, ZoneResource.MAP, ZoneResource.TEXT)) {
            check(master.sharing(res, NEW).isEmpty() && master.sharing(res, FIELD).isEmpty(), "Maps share " + res);
        }
        verify(ws, TOWN, index, script, flag, master);
        verify(ws, NEW, index, script, flag, master);
        verify(ws, FIELD, 0, fieldScript, flag, master);
        checkOtherEntries(source, ws, ZONE_DATA, TOWN);
        checkOtherEntries(source, ws, STORYTEXT, town.header.textID);
        checkOtherEntries(source, ws, ArchiveType.GAMETEXT, LocationNames.gametextIndex(ws));
        checkOtherEntries(source, ws, ArchiveType.AREA_DATA, AreaForker.AD_GLOBAL_TABLE);
        for (ArchiveType type : Arrays.asList(ArchiveType.FIELD_DATA, ArchiveType.MAP_MATRIX,
                ArchiveType.NPC_REGISTRIES)) checkOtherEntries(source, ws, type, -1);
        System.out.println("Passed map creation, two-way doors and independent event scripts.");
    }
}
