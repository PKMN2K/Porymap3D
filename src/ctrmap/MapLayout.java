package ctrmap;

import ctrmap.formats.h3d.BuildingCatalog;
import ctrmap.formats.tilemap.TilePalette;
import ctrmap.formats.tilemap.Tilemap;
import ctrmap.MapPainter.Placed;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;

/** Portable design for one ORAS region. Never store game bytes or an output zone in a design. */
public final class MapLayout {
    public static final int SIZE = MapPainter.DIM;
    public static final int MAX_LEVEL = 6;
    private static final int MAGIC = 0x50334c01; // P3L v1
    public final TilePalette[][] ground = new TilePalette[SIZE][SIZE];
    public final int[][] level = new int[SIZE][SIZE];
    public final List<Placed> objects = new ArrayList<>();

    public MapLayout() {
        for (TilePalette[] row : ground) Arrays.fill(row, TilePalette.GRASS);
    }

    public MapLayout copy() {
        MapLayout out = new MapLayout();
        for (int y = 0; y < SIZE; y++) {
            out.ground[y] = ground[y].clone();
            out.level[y] = level[y].clone();
        }
        out.objects.addAll(objects);
        return out;
    }

    public boolean same(MapLayout other) {
        return other != null && Arrays.deepEquals(ground, other.ground)
            && Arrays.deepEquals(level, other.level) && objects.equals(other.objects);
    }

    /** The movement editor lacks visual identities, heights and building metadata. */
    public static MapLayout fromMovement(Tilemap source) {
        MapLayout out = new MapLayout();
        for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) {
            byte[] b = source.getTileData(x, y);
            TilePalette t = MapPainter.terrainOf(b[0]&255,b[1]&255,b[2]&255,b[3]&255);
            out.ground[y][x] = t == null || t == TilePalette.VOID ? TilePalette.ROCK : t;
        }
        return out;
    }

    /** A small original example with a stream, two banks, a trail and a raised terrace. */
    public static MapLayout example() {
        MapLayout m = new MapLayout();
        for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) {
            int stream = 24 + (int)Math.round(2.7*Math.cos(y*0.22));
            int bank = Math.abs(x-stream);
            TilePalette t = TilePalette.GRASS;
            if (y <= 10 && x < 16 && x+y < 23) m.level[y][x] = 1;
            if (x < 9 && y < 5 && x+y < 11) m.level[y][x] = 2;
            if (x>3 && x<10 && y>=14 && y<=18 || x>=30 && x<=36 && y>=8 && y<=13
                    || y>=27 && y<=34 && x>=16 && x<=19 || x>=29 && x<=33 && y>=28 && y<=31)
                t = TilePalette.TALL_GRASS;
            if (bank==3 && y<16 || bank==3 && y>26) t = TilePalette.SAND;
            if (bank<3) t = TilePalette.WATER;
            if (x>=10 && x<=11 && y>=7 || y>=20 && y<=21 && x>=10 && x<=33 ||
                    x>=32 && x<=33 && y>=17 && y<=24)
                t = bank<=3 ? TilePalette.WALKWAY : TilePalette.PATH;
            if (x>=10 && x<=11 && y==10) t = TilePalette.STAIRS_Z;
            if ((x==0 || y==0 || x==SIZE-1 || y==SIZE-1) && bank>2 && t!=TilePalette.PATH)
                t = TilePalette.ROCK;
            m.ground[y][x] = t;
        }
        for (BuildingCatalog.Entry entry : BuildingCatalog.entries()) {
            if ("Roadside tree".equals(entry.name)) {
                for (int[] p : new int[][]{{3,7},{5,24},{8,28},{3,32},{14,15},{31,4},{35,24},{30,35}})
                    m.objects.add(new Placed(entry,p[0],p[1],true));
            }
            if ("Oldale-style house".equals(entry.name)) m.objects.add(new Placed(entry,30,15,false));
        }
        return m;
    }

    public Placed at(int x, int y) {
        for (Placed p : objects) if (p.contains(x,y)) return p;
        return null;
    }

    public String placementProblem(Placed p) {
        int w = p.e.tilesW(), h = p.e.tilesH();
        if (p.tx<0 || p.ty<0 || w<1 || h<1 || p.tx+w>SIZE || p.ty+h>SIZE)
            return "Keep the full footprint inside the map.";
        for (int y=p.ty; y<p.ty+h; y++) for (int x=p.tx; x<p.tx+w; x++) {
            if (level[y][x] != level[p.ty][p.tx]) return "Level the ground beneath " + p.e.name + ".";
            Placed existing = at(x,y);
            if (existing != null && existing != p) return "Overlaps " + existing.e.name + ".";
        }
        return null;
    }

    public void fill(int x, int y, TilePalette tile, int elevation) {
        TilePalette oldTile = ground[y][x];
        int oldLevel = level[y][x];
        boolean paintLevel = tile == null;
        if (paintLevel ? oldLevel == elevation : oldTile == tile) return;
        ArrayDeque<Integer> todo = new ArrayDeque<>();
        todo.add(y*SIZE+x);
        while (!todo.isEmpty()) {
            int i = todo.removeFirst();
            int u = i%SIZE, v = i/SIZE;
            if (paintLevel ? level[v][u] != oldLevel : ground[v][u] != oldTile) continue;
            if (paintLevel) level[v][u] = elevation;
            else ground[v][u] = tile;
            if (u>0) todo.add(i-1);
            if (u+1<SIZE) todo.add(i+1);
            if (v>0) todo.add(i-SIZE);
            if (v+1<SIZE) todo.add(i+SIZE);
        }
    }

    private static String key(BuildingCatalog.Entry e) {
        return BuildingCatalog.boxKey(e.donorRegion,e.tx0,e.ty0,e.tx1,e.ty1) + "/" + e.kind + "/" + e.name;
    }

    /** Stable terrain names keep grass and path distinct despite identical movement bytes. */
    public byte[] encode() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(MAGIC);
            out.writeInt(SIZE);
            for (int y=0; y<SIZE; y++) for (int x=0; x<SIZE; x++) {
                out.writeUTF(ground[y][x].name());
                out.writeByte(level[y][x]);
            }
            out.writeInt(objects.size());
            for (Placed p : objects) {
                out.writeUTF(key(p.e));
                out.writeByte(p.tx);
                out.writeByte(p.ty);
                out.writeBoolean(p.passengers);
            }
            CRC32 crc = new CRC32();
            crc.update(bytes.toByteArray());
            out.writeInt((int)crc.getValue());
        }
        return bytes.toByteArray();
    }

    public void write(Path path) throws IOException {
        Path target = path.toAbsolutePath();
        Files.createDirectories(target.getParent());
        Path tmp = Files.createTempFile(target.getParent(), ".layout-", ".tmp");
        try {
            Files.write(tmp, encode());
            try {
                Files.move(tmp,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(tmp,target,StandardCopyOption.REPLACE_EXISTING);
            }
        } finally { Files.deleteIfExists(tmp); }
    }

    public static MapLayout read(Path path) throws IOException {
        if (Files.size(path)>1024*1024 || Files.size(path)<16) throw new IOException("Invalid layout size.");
        byte[] bytes = Files.readAllBytes(path);
        CRC32 crc = new CRC32();
        crc.update(bytes,0,bytes.length-4);
        MapLayout m = new MapLayout();
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (in.readInt()!=MAGIC || in.readInt()!=SIZE) throw new IOException("Expected a Porymap3D layout v1.");
            for (int y=0; y<SIZE; y++) for (int x=0; x<SIZE; x++) {
                m.ground[y][x] = TilePalette.valueOf(in.readUTF());
                m.level[y][x] = in.readUnsignedByte();
                if (m.ground[y][x]==TilePalette.VOID || m.level[y][x]>MAX_LEVEL)
                    throw new IOException("Invalid tile at " + x + ", " + y);
            }
            int n = in.readInt();
            if (n<0 || n>SIZE*SIZE) throw new IOException("Invalid object count.");
            Map<String,BuildingCatalog.Entry> entries = new HashMap<>();
            if (n>0) for (BuildingCatalog.Entry e : BuildingCatalog.entries()) entries.put(key(e),e);
            for (int i=0; i<n; i++) {
                String name = in.readUTF();
                BuildingCatalog.Entry e = entries.get(name);
                if (e==null) throw new IOException("Missing catalog entry " + name);
                Placed p = new Placed(e,in.readUnsignedByte(),in.readUnsignedByte(),in.readBoolean());
                String reason = m.placementProblem(p);
                if (reason!=null) throw new IOException(reason);
                m.objects.add(p);
            }
            if (in.readInt()!=(int)crc.getValue() || in.read()!=-1)
                throw new IOException("Layout checksum failed. The file may be damaged.");
        } catch (IllegalArgumentException ex) {
            throw new IOException("Unknown terrain in layout.",ex);
        }
        return m;
    }
}
