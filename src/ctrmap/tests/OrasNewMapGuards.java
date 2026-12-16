package ctrmap.tests;

import ctrmap.LoadedZone;
import ctrmap.MapLayout;
import ctrmap.MapPainter;
import ctrmap.MasterTable;
import ctrmap.NewMapWizard;
import ctrmap.Workspace;
import ctrmap.WorkspaceSession;
import ctrmap.WorkspaceUnit;
import ctrmap.ZoneAppender;
import ctrmap.ZoneResource;
import ctrmap.formats.codepatch.Ips;
import ctrmap.formats.codepatch.ZoneLimitPatch;
import ctrmap.formats.containers.ContainerBytes;
import ctrmap.formats.containers.ZO;
import ctrmap.formats.mapmatrix.MapMatrix;
import ctrmap.formats.scripts.EventSequence;
import ctrmap.formats.scripts.MsgWrapperInjector;
import ctrmap.formats.scripts.NpcTemplates;
import ctrmap.formats.text.GFMessageFile;
import ctrmap.formats.text.LocationNames;
import ctrmap.formats.tilemap.PaintedHeights;
import ctrmap.formats.zone.Zone;
import ctrmap.formats.zone.ZoneEntities.NPC;
import ctrmap.gamedef.ArchiveType;
import ctrmap.gamedef.GameProfile;
import ctrmap.gamedef.GameType;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import static ctrmap.gamedef.ArchiveType.*;

/** Optional retail regression test. Writes only to a disposable copy of the supplied archives. */
public final class OrasNewMapGuards {
	private OrasNewMapGuards() {}

	private static void check(boolean ok, String why) {
		if (!ok) throw new AssertionError(why);
	}

	private static File copy(File romfs) throws IOException {
		GameProfile oras = GameProfile.of(GameType.ORAS);
		check(GameProfile.detect(romfs) == oras, "Expected an extracted ORAS game.");
		File game = Scratch.dir("new-map-romfs-");
		Set<String> entries = new HashSet<>();
		for (ArchiveType type : WorkspaceSession.requiredArchives()) entries.add(oras.archivePath(type));
		entries.add(oras.detectFile());
		entries.add(oras.archivePath(STORYTEXT));
		for (String path : entries) {
			File dest = new File(game, path);
			Files.createDirectories(dest.getParentFile().toPath());
			Files.copy(new File(romfs, path).toPath(), dest.toPath());
		}
		return game;
	}

	private static WorkspaceSession open(File game) throws Exception {
		Workspace.reset();
		WorkspaceSession ws = WorkspaceSession.open(Scratch.dir("new-map-edits-"), game);
		ws.prepareDirectories();
		Workspace.install(ws);
		return ws;
	}

	private static void pack(WorkspaceSession ws) throws IOException {
		// This scratch game contains only the working archives. No pristine deployment copy is needed.
		for (String warning : ws.packArchives((percent, status) -> {})) {
			check(warning.contains(ws.originalSnapshotDir().toString()), warning);
		}
	}

	private static Zone zone(WorkspaceSession ws, int id) {
		return new Zone(new ZO(ws.getWorkspaceFile(ZONE_DATA, id), ws), ws.game());
	}

	private static void checkDoor(WorkspaceSession ws, int id, int index) {
		Zone z = zone(ws, id);
		ctrmap.formats.zone.ZoneEntities.Warp warp = z.entities.warps.get(index);
		check(warp.faceDirection == 1 && warp.transitionType == 3, "New doors must face south");
		int x = warp.x / 18, y = warp.y / 18;
		MapMatrix.Grid g = MapMatrix.Grid.of(ws.getArchive(MAP_MATRIX).getDecompressedEntry(z.header.mapmatrixID));
		byte[] region = ws.getArchive(FIELD_DATA).getDecompressedEntry(g.id(x/40, y/40));
		byte[] tiles = ContainerBytes.subfile(region, 0);
		int at = 4 + ((y%40)*40 + x%40)*4;
		check(ctrmap.util.LittleEndian.i32(tiles, at) == 0x01000021, "Missing native blocked door");
		check(PaintedHeights.walkableTiles(tiles)[y%40 + 1][x%40], "Door has no southern approach");
	}

	private static void editSpare(WorkspaceSession ws, int id) throws Exception {
		Zone z = zone(ws, id);
		check(z.entities.npcs.isEmpty() && z.entities.warps.isEmpty() && z.entities.furniture.isEmpty()
			&& z.entities.triggers1.isEmpty() && z.entities.triggers2.isEmpty(), "Spare inherited events");
		LoadedZone loaded = new LoadedZone();
		loaded.open(id, z);
		int[] region = MapPainter.firstRegionCell(loaded);
		check(region != null && region[1] == 0 && region[2] == 0, "No editable region for " + id);
		MapLayout design = new MapLayout();
		MapPainter.loadFromRegion(region[0], design.ground);
		check(design.ground[20][20] != null, "Cannot read blank canvas");
		try (WorkspaceUnit edit = WorkspaceUnit.begin("Spare map " + id, ws)) {
			NPC person = NpcTemplates.makeScriptedNpc(NpcTemplates.measuredOn(ws.game()), 0, 221, 0, 19, 20);
			z.entities.npcs.add(person);
			File file = ws.getWorkspaceFile(STORYTEXT, z.header.textID);
			GFMessageFile text = new GFMessageFile(Files.readAllBytes(file.toPath()));
			EventSequence.install(z, id, person, Collections.singletonList(EventSequence.Step.message("Map " + id)),
				text, MsgWrapperInjector.donorFrom(ws), (bank, messages) -> {
					check(bank == z.header.textID, "Wrong private text bank");
					WorkspaceUnit.write(file, messages.write());
					ws.addPersist(file);
				});
			z.entities.modified = true;
			z.store();
			edit.commit();
		}
	}

	public static void main(String[] args) throws Exception {
		check(args.length == 2, "Supply an extracted Omega Ruby RomFS and decompressed code.bin.");
		File game = copy(new File(args[0]));
		byte[] code = Files.readAllBytes(Paths.get(args[1]));
		WorkspaceSession ws = open(game);
		int first = ZoneLimitPatch.BASE_ZONES;
		check(MasterTable.read(ws).zones() == first, "Expected an unmodified game");
		File patch = NewMapWizard.patchFile(ws);
		byte[] invalid = new byte[]{1,2,3};
		Files.write(patch.toPath(), invalid);
		File names = ws.getWorkspaceFile(GAMETEXT, LocationNames.gametextIndex(ws));
		File original = ws.getWorkspaceFile(ZONE_DATA, 6);
		byte[] beforeNames = Files.readAllBytes(names.toPath()), beforeSource = Files.readAllBytes(original.toPath());
		NewMapWizard.Options options = new NewMapWizard.Options(6, "Harbour Path");
		options.width = 2;
		options.height = 2;
		options.link = true;
		options.sourceX = 98;
		options.sourceY = 173;
		options.targetX = 41;
		options.targetY = 40;
		try {
			NewMapWizard.create(ws, options, code);
			throw new AssertionError("The loader overwrote a malformed IPS patch");
		} catch (IllegalStateException refused) {
			check(refused.getMessage().contains("IPS"), refused.toString());
		}
		check(ws.pendingCompressionSnapshot().isEmpty() && ws.persistPaths().isEmpty(), "Aborted append staged edits");
		check(Arrays.equals(beforeSource, Files.readAllBytes(original.toPath())), "Aborted append changed a source door");
		check(Arrays.equals(beforeNames, Files.readAllBytes(names.toPath())), "Aborted append renamed a location");
		check(Arrays.equals(invalid, Files.readAllBytes(patch.toPath())), "Existing patch was replaced");
		check(MasterTable.read(ws).zones() == first, "The master moved during rollback");

		byte[] mod = Ips.write(Collections.singletonList(Ips.record(10, new byte[]{42}, 0, 1)));
		Files.write(patch.toPath(), mod);
		NewMapWizard.Result result = NewMapWizard.create(ws, options, code);
		check(result.zone == first && result.count == first + 4, "Unexpected zone range");
		check(Ips.apply(code, Files.readAllBytes(patch.toPath()))[10] == 42, "An unrelated patch disappeared");
		pack(ws);
		NewMapWizard.verifyPacked(ws, options, result);
		ws = open(game);
		MasterTable master = MasterTable.read(ws);
		checkDoor(ws, options.source, result.sourceWarp);
		checkDoor(ws, first, result.targetWarp);
		MapMatrix.Grid g = MapMatrix.Grid.of(ws.getArchive(MAP_MATRIX).getDecompressedEntry(master.id(ZoneResource.MAP, first)));
		check(g.width == 2 && g.height == 2, "Wrong blank canvas size");
		Set<Integer> regions = new HashSet<>();
		for (int i = 0; i < 4; ++i) {
			check(regions.add(g.id(i)), "Two cells share a region");
			byte[] region = ws.getArchive(FIELD_DATA).getDecompressedEntry(g.id(i));
			boolean[][] open = PaintedHeights.walkableTiles(ContainerBytes.subfile(region, 0));
			check(open[i < 2 ? 39 : 0][i%2 == 0 ? 39 : 0], "The centre seam blocks movement");
			check(!open[i < 2 ? 0 : 39][i%2 == 0 ? 0 : 39], "The border is open");
		}
		for (int id = first+1; id < result.count; ++id) {
			for (ZoneResource r : ZoneAppender.madePrivate()) check(master.sharing(r, id).isEmpty(), "Shared " + r);
			editSpare(ws, id);
		}
		pack(ws);
		ws = open(game);
		for (int id = first + 1; id < result.count; ++id) {
			Zone z = zone(ws, id);
			check(z.entities.npcs.size() == 1, "Lost the new NPC in spare " + id);
			GFMessageFile text = new GFMessageFile(ws.getArchive(STORYTEXT).getDecompressedEntry(z.header.textID));
			List<EventSequence.Step> steps = EventSequence.read(z.s, z.entities.npcs.get(0).script, text);
			check(steps.size() == 1 && ("Map " + id).equals(steps.get(0).text), "Lost the local script of " + id);
		}
		check(zone(ws, first).entities.npcs.isEmpty(), "A spare map changed its sibling");
		System.out.println("Passed rollback, IPS merging, a multi-region canvas and three independently scripted spare maps.");
		Workspace.reset();
	}
}
