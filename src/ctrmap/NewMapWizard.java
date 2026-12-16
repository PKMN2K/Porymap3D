package ctrmap;

import ctrmap.formats.codepatch.ZoneLimitPatch;
import ctrmap.formats.containers.ContainerBytes;
import ctrmap.formats.containers.GR;
import ctrmap.formats.containers.MM;
import ctrmap.formats.containers.ZO;
import ctrmap.formats.garc.GARC;
import ctrmap.formats.zone.ZoneBudget;
import ctrmap.formats.encounters.EnPack;
import ctrmap.formats.tilemap.PaintedHeights;
import ctrmap.formats.tilemap.TilePalette;
import ctrmap.formats.h3d.RegionFactory;
import ctrmap.formats.mapmatrix.MapMatrix;
import ctrmap.formats.scripts.GFLPawnScript;
import ctrmap.formats.scripts.ZoneScriptAnalyzer;
import ctrmap.formats.text.GFMessageFile;
import ctrmap.formats.text.LocationNames;
import ctrmap.formats.zone.ZoneEntities;
import ctrmap.formats.zone.ZoneEntities.Warp;
import ctrmap.gamedef.ArchiveType;
import ctrmap.gamedef.GameType;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import static ctrmap.gamedef.ArchiveType.*;
import static ctrmap.util.LittleEndian.*;

/** Creates an ORAS map together with the new zone table, private resources and matching executable patch. */
public final class NewMapWizard {
	private NewMapWizard() {}

	/** Modal editor entry point. Returns the freshly packed zone ID or -1 on cancellation or failure. */
	public static int show(javax.swing.JFrame owner, WorkspaceSession ws, int sourceZone,
			ctrmap.humaninterface.SaveHistory history, Runnable reread) {
		return NewMapForm.open(owner, ws, sourceZone, history, reread);
	}

	public static final class Options {
		public final int source;
		public final String name;
		public boolean blank = true, copyEvents, link;
		/** Size of a new canvas in 40-tile regions. Copies keep the original layout. */
		public int width = 1, height = 1;
		/** Existing warp index, or -1 to add a new one at the specified tile. */
		public int sourceWarp = -1, targetWarp = -1;
		public int sourceX, sourceY, sourceZ, targetX = 20, targetY = 20, targetZ;
		public Options(int source, String name) {
			this.source = source;
			this.name = name == null ? "" : name.trim();
		}
	}

	public static final class Result {
		public final int zone, count, nameLine, sourceWarp, targetWarp;
		/** The standalone zone patch. The workspace copy also includes any pre-existing IPS records. */
		public final byte[] ips;
		Result(ZoneAppender.AppendResult a, int line, int[] link, byte[] patch) {
			zone = a.firstNewZone;
			count = a.newZoneCount;
			nameLine = line;
			sourceWarp = link[0];
			targetWarp = link[1];
			ips = patch;
		}
	}

	public static File patchFile(WorkspaceSession ws) {
		return new File(ws.workspaceDir(), "code.ips");
	}

	private static File entry(WorkspaceSession ws, ArchiveType type, int id) throws IOException {
		File f = ws.getWorkspaceFile(type, id);
		if (f == null || !f.isFile()) throw new IOException("Missing " + type + " entry " + id + ".");
		return f;
	}

	private static File output(WorkspaceSession ws, ArchiveType type, int id) {
		return new File(ws.getExtractionDirectory(type), Integer.toString(id));
	}

	private static byte[] read(File f) throws IOException {
		return Files.readAllBytes(f.toPath());
	}

	static void requireGame(WorkspaceSession ws) throws IOException {
		if (ws == null || ws.game() != GameType.ORAS || ws.isReadOnly()) {
			throw new IOException("Open a writable Omega Ruby project with a supported game executable.");
		}
	}

	/** Stages a complete map. Call packArchives before opening the new index or appending again. */
	public static Result create(WorkspaceSession ws, Options o, byte[] code) throws IOException {
		requireGame(ws);
		if (o.name.isEmpty() || o.name.length() > 36 || o.name.matches(".*[\\p{Cntrl}\\\\].*")) {
			throw new IOException("Enter a map name of 1–36 characters without control codes.");
		}
		if (o.blank && (o.width < 1 || o.width > 8 || o.height < 1 || o.height > 8)) {
			throw new IOException("Choose between 1 and 8 regions on each axis.");
		}
		if (o.blank && o.copyEvents) throw new IOException("Copying events requires the original map layout.");
		ZoneLimitPatch.verify(code);
		try (WorkspaceUnit unit = WorkspaceUnit.begin("Create " + o.name, ws)) {
			ZoneAppender.AppendResult a = ZoneAppender.appendZones(ws, 1, o.source, true,
				(zones, master, first, real) -> geometry(ws, o, zones, master, first));
			File masterFile = output(ws, ZONE_DATA, a.newZoneCount);
			MasterTable master = MasterTable.detached(read(masterFile), a.newZoneCount);
			byte[] ips = ZoneLimitPatch.buildIPS(a.patchZones, code, master.bytes());
			int dst = a.firstNewZone;
			ZO target = new ZO(output(ws, ZONE_DATA, dst), ws);
			int line = name(ws, o.name, target, master, dst);
			WorkspaceUnit.write(masterFile, master.bytes());

			// Spares must never run the source map's startup code on an empty canvas.
			byte[] empty = emptyEvents(ws);
			for (int i = o.copyEvents ? dst + 1 : dst; i < a.newZoneCount; ++i) {
				ZO z = new ZO(output(ws, ZONE_DATA, i), ws);
				for (int n = 1; n <= 4; ++n) z.storeFile(n, ContainerBytes.subfile(empty, n));
			}
			target = new ZO(output(ws, ZONE_DATA, dst), ws);
			ZoneEntities events = entities(target);
			boolean changed = false;
			for (Warp w : events.warps) {
				if (w.targetZone == o.source) {
					w.targetZone = dst;
					changed = true;
				}
			}
			int[] link = {-1, -1};
			if (o.link) {
				ZO source = new ZO(entry(ws, ZONE_DATA, o.source), ws);
				ZoneEntities original = entities(source);
				link[0] = door(ws, master, original, o.sourceWarp, o.sourceX, o.sourceY, o.sourceZ,
					o.source, master.id(ZoneResource.MAP, o.source), false, false);
				link[1] = door(ws, master, events, o.targetWarp, o.targetX, o.targetY, o.targetZ,
					dst, master.id(ZoneResource.MAP, dst), true, o.blank);
				Warp in = original.warps.get(link[0]), out = events.warps.get(link[1]);
				in.targetZone = dst;
				in.targetWarpId = link[1];
				out.targetZone = o.source;
				out.targetWarpId = link[0];
				source.storeFile(1, original.assembleData());
				changed = true;
			}
			if (changed) target.storeFile(1, events.assembleData());
			for (int index = dst; index < a.newZoneCount; index++) {
				byte[] data = read(output(ws, ZONE_DATA, index));
				checkPrivate(master, index, data);
				ZoneBudget.check(index, data);
				int text = master.id(ZoneResource.TEXT, index);
				ZoneBudget.checkStory(text, read(output(ws, STORYTEXT, text)).length);
			}
			if (o.link) ZoneBudget.check(o.source, read(entry(ws, ZONE_DATA, o.source)));
			Exports.zoneLimitPatch(patchFile(ws), ips);
			unit.commit();
			return new Result(a, line, link, ips);
		}
	}

	/** Verify archive contents independently of the extraction cache before opening the map. */
	public static void verifyPacked(WorkspaceSession ws, Options o, Result r) throws IOException {
		GARC zones = ws.getArchive(ZONE_DATA);
		if (ZoneTables.zoneCount(zones, ws.profile()) != r.count) throw new IOException("The zone count did not update.");
		MasterTable master = MasterTable.detached(zones.getDecompressedEntry(r.count), r.count);
		EnPack.parse(zones.getDecompressedEntry(r.count+1), r.count);
		for (int i = r.zone; i < r.count; i++) {
			byte[] data = zones.getDecompressedEntry(i);
			checkPrivate(master, i, data);
			if (!zones.isEntryCompressed(i) || !Arrays.equals(data, read(output(ws, ZONE_DATA, i)))) {
				throw new IOException("Map " + i + " did not survive packing.");
			}
			int text = master.id(ZoneResource.TEXT, i);
			if (!Arrays.equals(ws.getArchive(STORYTEXT).getDecompressedEntry(text), read(output(ws, STORYTEXT, text)))) {
				throw new IOException("The dialogue for map " + i + " did not survive packing.");
			}
			int mat = master.id(ZoneResource.MAP, i);
			byte[] matrix = ws.getArchive(MAP_MATRIX).getDecompressedEntry(mat);
			if (!Arrays.equals(matrix, read(output(ws, MAP_MATRIX, mat)))) {
				throw new IOException("The matrix for map " + i + " did not survive packing.");
			}
			MapMatrix.Grid grid = MapMatrix.Grid.of(matrix);
			for (int j = 0; j < grid.cells(); j++) {
				int id = grid.id(j);
				if (id != 0xffff && (id >= ws.getArchive(FIELD_DATA).length ||
					!Arrays.equals(ws.getArchive(FIELD_DATA).getDecompressedEntry(id), read(output(ws, FIELD_DATA, id))))) {
					throw new IOException("The region " + id + " of map " + i + " did not survive packing.");
				}
			}
		}
		byte[] names = ws.getArchive(GAMETEXT).getDecompressedEntry(LocationNames.gametextIndex(ws));
		if ((u16(master.row(r.zone), ZoneManager.PARENTMAP_OFFSET) & ZoneManager.PARENTMAP_MASK) != r.nameLine
			|| !o.name.equals(new GFMessageFile(names).getLine(r.nameLine))) {
			throw new IOException("The location name was not packed correctly.");
		}
		if (o.link) {
			Warp in = new ZoneEntities(ContainerBytes.subfile(zones.getDecompressedEntry(o.source), 1)).warps.get(r.sourceWarp);
			Warp out = new ZoneEntities(ContainerBytes.subfile(zones.getDecompressedEntry(r.zone), 1)).warps.get(r.targetWarp);
			if (in.targetZone != r.zone || out.targetZone != o.source ||
				in.targetWarpId != r.targetWarp || out.targetWarpId != r.sourceWarp)
				throw new IOException("The two warp destinations do not match.");
		}
	}

	private static ZoneEntities entities(ZO zone) throws IOException {
		byte[] bytes = zone.getFile(1);
		ZoneEntities e = new ZoneEntities(bytes);
		if (!Arrays.equals(e.assembleData(), bytes)) {
			throw new IOException("This map's event data cannot be written back losslessly. Its events were left intact.");
		}
		return e;
	}

	private static void checkPrivate(MasterTable table, int zone, byte[] bytes) throws IOException {
		for (ZoneResource r : ZoneAppender.madePrivate()) {
			if (!table.sharing(r, zone).isEmpty() || r.idIn(bytes) != table.id(r, zone)) {
				throw new IOException("Map " + zone + " has an inconsistent or shared " + r.label + ".");
			}
		}
	}

	/** Empty maps keep an executable local dispatch, so a new event can be added immediately. */
	private static byte[] emptyEvents(WorkspaceSession ws) throws IOException {
		GARC archive = ws.getArchive(ZONE_DATA);
		for (int id : new int[]{473, 474, 2, 3, 4}) {
			byte[] z = archive.getDecompressedEntry(id);
			byte[] local = ContainerBytes.subfile(z, 2), block = ContainerBytes.subfile(z, 1);
			if (local == null || local.length != 168 || block == null || block.length != 192) continue;
			ZoneEntities e = new ZoneEntities(block);
			if (!e.npcs.isEmpty() || !e.warps.isEmpty() || !e.furniture.isEmpty()
				|| !e.triggers1.isEmpty() || !e.triggers2.isEmpty()) continue;
			GFLPawnScript script = new GFLPawnScript(local);
			script.decompressThis();
			if (ZoneScriptAnalyzer.findDispatch(script) != null
				&& ZoneScriptAnalyzer.findDispatchEpilogue(script) != null) return z;
		}
		throw new IOException("The game's empty event templates have changed. A clean ORAS template is required.");
	}

	private static int door(WorkspaceSession ws, MasterTable master, ZoneEntities events, int id, int x, int y, int z,
		int zone, int matrix, boolean returning, boolean blank) throws IOException {
		if (id >= 0) {
			if (id >= events.warps.size()) throw new IOException("Map " + zone + " has no warp #" + id + ".");
			if (events.warps.get(id).directionality != 0)
				throw new IOException("Pick a bidirectional warp on map " + zone + ".");
			return id;
		}
		if (id != -1 || x < 0 || y < 0 || x > 1819 || y > 1819 || z < Short.MIN_VALUE || z > Short.MAX_VALUE)
			throw new IOException("The warp coordinates are outside the game's range.");
		byte[] bytes = read(returning ? output(ws, MAP_MATRIX, matrix) : entry(ws, MAP_MATRIX, matrix));
		MapMatrix.Grid g = MapMatrix.Grid.of(bytes);
		if (x/40 >= g.width || y/40 >= g.height || g.id(x/40, y/40) == 0xffff
			|| g.hasZoneLayer && u16(bytes, g.zoneLayerOffset() + 2 * (y/10 * 4 * g.width + x/10)) != zone)
			throw new IOException("Tile (" + x + ", " + y + ") is outside map " + zone + ".");
		if (blank && (x < 1 || y < 1 || x >= g.width*40-1 || y >= g.height*40-1 || z != 0))
			throw new IOException("Choose a tile inside the new map's border at height 0.");
		int region = g.id(x/40, y/40);
		GR gr = new GR(returning ? output(ws, FIELD_DATA, region) : entry(ws, FIELD_DATA, region), ws);
		byte[] tiles = gr.getFile(0);
		boolean[][] walkable = PaintedHeights.walkableTiles(tiles);
		if (walkable == null || !walkable[y%40][x%40]) throw new IOException("Choose a walkable tile in map " + zone + ".");
		// A retail exterior doorway is blocked. The player's entry and exit tile is just south.
		if (!returning) checkRegionOwners(ws, master, g, matrix, zone, region);
		if ((y+1)/40 >= g.height || g.id(x/40,(y+1)/40) == 0xffff ||
			(g.hasZoneLayer && u16(bytes, g.zoneLayerOffset() + 2*((y+1)/10 * 4 * g.width + x/10)) != zone))
			throw new IOException("Leave a tile south of the door on map " + zone + ".");
		if (y%40 == 39) {
			int south = g.id(x/40,(y+1)/40);
			walkable = PaintedHeights.walkableTiles(new GR(entry(ws, FIELD_DATA, south), ws).getFile(0));
		}
		if (walkable == null || !walkable[(y+1)%40][x%40])
			throw new IOException("Leave a walkable tile immediately south of the door on map " + zone + ".");
		if (!spaceForDoor(events, x, y))
			throw new IOException("Another event covers this door or its approach in map " + zone + ".");
		Warp w = new Warp();
		w.x = x * 18 + 9;
		w.y = y * 18 + 9;
		w.z = z;
		w.faceDirection = 1;
		w.transitionType = 3;
		int at = 4 + ((y%40)*40 + x%40)*4;
		for (int i = 0; i < 4; ++i) tiles[at+i] = (byte)TilePalette.DOOR.tuple[i];
		gr.storeFile(0, tiles);
		events.warps.add(w);
		return events.warps.size() - 1;
	}

	// A matrix may carry several towns. On those maps the quarter-cell owner has already
	// been checked. An alias of the same region elsewhere would also get a blocked tile.
	private static void checkRegionOwners(WorkspaceSession ws, MasterTable table, MapMatrix.Grid grid,
			int matrix, int zone, int region) throws IOException {
		String problem = "This door would block a tile in another location. Give the source map its own "
			+ "geometry or reuse an existing door.";
		if (!grid.hasZoneLayer && !table.sharing(ZoneResource.MAP, zone).isEmpty()) throw new IOException(problem);
		int occurrences = 0;
		for (int i = 0; i < grid.cells(); i++) if (grid.id(i) == region) occurrences++;
		if (occurrences != 1) throw new IOException(problem);
		Set<Integer> checked = new HashSet<>();
		checked.add(matrix);
		GARC archive = ws.getArchive(MAP_MATRIX);
		for (int i = 0; i < table.zones(); i++) {
			int id = table.id(ZoneResource.MAP, i);
			if (!checked.add(id)) continue;
			File staged = output(ws, MAP_MATRIX, id);
			byte[] bytes = staged.isFile() ? read(staged) : archive.getDecompressedEntry(id);
			MapMatrix.Grid other = MapMatrix.Grid.of(bytes);
			for (int j = 0; j < other.cells(); j++) if (other.id(j) == region) throw new IOException(problem);
		}
	}

	private static boolean overlaps(int x, int y, int px, int py, int width, int height) {
		return x >= px && y+1 >= py && x < px + Math.max(1, width) && y < py + Math.max(1, height);
	}

	static boolean spaceForDoor(ZoneEntities events, int x, int y) {
		for (Warp w : events.warps)
			if (overlaps(x, y, Math.floorDiv(w.x, 18), Math.floorDiv(w.y, 18), w.w, w.h)) return false;
		for (ZoneEntities.NPC n : events.npcs)
			if (overlaps(x, y, n.xTile, n.yTile, 1, 1)) return false;
		for (ZoneEntities.Prop p : events.furniture)
			if (overlaps(x, y, p.x, p.y, p.w, p.h)) return false;
		for (ZoneEntities.Trigger t : events.triggers1)
			if (overlaps(x, y, t.x, t.y, t.w, t.h)) return false;
		for (ZoneEntities.Trigger t : events.triggers2)
			if (overlaps(x, y, t.x, t.y, t.w, t.h)) return false;
		return true;
	}

	// A pending append has moved the master, so use the detached grown table until packing.
	private static int name(WorkspaceSession ws, String name, ZO target, MasterTable master, int zone) throws IOException {
		File file = entry(ws, GAMETEXT, LocationNames.gametextIndex(ws));
		GFMessageFile names = new GFMessageFile(read(file));
		int off = ZoneManager.PARENTMAP_OFFSET, mask = ZoneManager.PARENTMAP_MASK;
		boolean[] used = new boolean[Math.min(mask + 1, names.getLineCount())];
		for (int i = 0; i < master.zones(); i++) {
			int line = u16(master.row(i), off) & mask;
			if (line < used.length) used[line] = true;
		}
		for (int i = 1; i < used.length; ++i) {
			if (used[i] || !names.getLine(i).trim().isEmpty()) continue;
			names.setLine(i, name);
			byte[] packed = names.write();
			if (!name.equals(new GFMessageFile(packed).getLine(i))) throw new IOException("That name cannot be encoded.");
			WorkspaceUnit.write(file, packed);
			ws.addPersist(file);
			byte[] header = target.getFile(0), row = master.row(zone);
			putU16(header, off, (u16(header, off) & ~mask) | i);
			putU16(row, off, (u16(row, off) & ~mask) | i);
			target.storeFile(0, header);
			master.setRow(zone, row);
			return i;
		}
		throw new IOException("The game has no unused blank location name. No other location was renamed.");
	}

	/** Give padding slots small, private 40×40 maps, even when the template spans several towns. */
	private static void geometry(WorkspaceSession ws, Options o, byte[][] zones, MasterTable master,
		int first) throws IOException {
		int oldMatrix = ZoneResource.MAP.idIn(zones[0]);
		if (!o.blank) {
			byte[][] one = {zones[0]};
			GeometryForker.forkAppendedZones(one, master, first, 1);
			zones[0] = one[0];
		}
		GARC fd = ws.getArchive(FIELD_DATA), mm = ws.getArchive(MAP_MATRIX);
		int region = GeometryForker.nextFreeRegion(ws, fd), matrix = GeometryForker.nextFreeMatrix(ws, mm);
		byte[] source = read(entry(ws, MAP_MATRIX, oldMatrix));
		int[][] candidates = MapMatrix.regionsOwnedBy(source, o.source);
		int donor = -1;
		if (region > 32767) throw new IOException("No more region IDs are available.");
		File sample = output(ws, FIELD_DATA, region);
		for (int[] cell : candidates) {
			if (cell[0] >= fd.length) continue;
			WorkspaceUnit.copy(entry(ws, FIELD_DATA, cell[0]), sample);
			GR gr = new GR(sample, ws);
			if (RegionFactory.blankOrThrow(gr, -1)) {
				if (gr.len > 5) gr.storeFile(5, new byte[128]);
				donor = cell[0];
				break;
			}
		}
		if (donor < 0) throw new IOException("This template has no ground model that can be flattened. Choose a different map.");
		byte[] flat = read(sample);
		boolean hasLayer = MapMatrix.Grid.of(source).hasZoneLayer;
		for (int i = o.blank ? 0 : 1; i < zones.length; ++i, ++matrix) {
			int w = i == 0 ? o.width : 1, h = i == 0 ? o.height : 1;
			if (region + w*h > 32768 || matrix > 32767) throw new IOException("Map resource IDs are exhausted.");
			File path = output(ws, MAP_MATRIX, matrix);
			WorkspaceUnit.touching(path);
			MapMatrix grid = new MapMatrix(new MM(path, 2, MM.MM_MAP_MATRIX, ws), w, h, hasLayer ? 1 : 0);
			grid.cambounds.get(0).south = 720 * h + 20;
			grid.cambounds.get(0).east = 720 * w + 20;
			for (int y = 0; y < h; ++y) {
				for (int x = 0; x < w; ++x, ++region) {
					File f = output(ws, FIELD_DATA, region);
					WorkspaceUnit.write(f, flat);
					ws.addPersist(f);
					ws.registerPendingCompression(FIELD_DATA, region, fd.isEntryCompressed(donor));
					grid.ids.set(x, y, (short)region);
					if (w > 1 || h > 1) {
						// RegionFactory encloses each region. Keep only the outer border.
						GR gr = new GR(f, ws);
						byte[] tiles = gr.getFile(0);
						for (int ty = 0; ty < 40; ty++) for (int tx = 0; tx < 40; tx++) {
							int gx = 40*x + tx, gy = 40*y + ty;
							if (gx > 0 && gx < w*40-1 && gy > 0 && gy < h*40-1) {
								putU16(tiles, 4 + (ty*40+tx)*4, 0x20);
								putU16(tiles, 6 + (ty*40+tx)*4, 0);
							}
						}
						gr.storeFile(0, tiles);
					}
				}
			}
			if (hasLayer) {
				for (int y = 0; y < h*4; ++y) for (int x = 0; x < w*4; ++x)
					grid.zones.set(x, y, (short)(first+i));
			}
			grid.write();
			ws.addPersist(path);
			ws.registerPendingCompression(MAP_MATRIX, matrix, mm.isEntryCompressed(oldMatrix));
			ZoneResource.MAP.setIn(zones[i], matrix);
			master.set(ZoneResource.MAP, first+i, matrix);
		}
	}
}
