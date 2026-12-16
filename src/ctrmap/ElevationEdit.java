package ctrmap;

import ctrmap.formats.containers.ContainerBytes;
import ctrmap.formats.gfcollision.GfColl;
import ctrmap.formats.h3d.BchMapModel;
import ctrmap.formats.h3d.RegionFactory;
import ctrmap.formats.mapmatrix.MapMatrix;
import ctrmap.formats.tilemap.PaintedHeights;
import ctrmap.formats.tilemap.PaintedRegionBuilder;
import ctrmap.formats.tilemap.TerrainLighting;
import ctrmap.formats.tilemap.TilePalette;
import ctrmap.gamedef.ArchiveType;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import static ctrmap.MapLayout.SIZE;

/** An elevation patch belongs to one matrix cell and the exact saved region it was drawn on. */
public final class ElevationEdit {
    private final LoadedZone loaded;
    private final WorkspaceSession source;
    private final int matrix;
    public final int zone, region, x, y;
    private final byte[] original, originalMatrix;
    private final MapLayout initial=new MapLayout();
    private final float[][] floor;

    public static int[][] cells(LoadedZone loaded) throws IOException {
        if (loaded==null || !loaded.isOpen() || loaded.index()<0)
            throw new IllegalStateException("Select an ORAS map first.");
        byte[] data=read(ArchiveType.MAP_MATRIX,loaded.open().header.mapmatrixID);
        return MapMatrix.regionsOwnedBy(data,loaded.index());
    }

    private static byte[] read(ArchiveType kind,int id) throws IOException {
        File file=Workspace.getWorkspaceFile(kind,id);
        if (file==null) throw new IOException("Missing "+kind+" entry "+id+".");
        return Files.readAllBytes(file.toPath());
    }

    public ElevationEdit(LoadedZone loaded,int[] cell) throws IOException {
        if (cell==null || cell.length!=3) throw new IllegalArgumentException("Choose a region.");
        this.loaded=loaded;
        source=Workspace.session();
        zone=loaded.index();
        matrix=loaded.open().header.mapmatrixID;
        region=cell[0];
        x=cell[1];
        y=cell[2];
        originalMatrix=read(ArchiveType.MAP_MATRIX,matrix);
        MapMatrix.Grid cells=MapMatrix.Grid.of(originalMatrix);
        boolean owned=false;
        for (int[] c:MapMatrix.regionsOwnedBy(originalMatrix,zone)) owned|=Arrays.equals(cell,c);
        if (!owned) throw new IllegalArgumentException("This region is outside the selected map.");
        int uses=0;
        for (int i=0;i<cells.cells();i++) if(cells.id(i)==region)uses++;
        if (uses!=1) throw new IllegalArgumentException("This region repeats across multiple cells. Give each cell an independent region first.");
        original=read(ArchiveType.FIELD_DATA,region);
        byte[] model=file(1), collision=file(2), movement=file(0);
        if (!BchMapModel.isMapModel(model) || !GfColl.isColl(collision))
            throw new IllegalArgumentException("This region needs a terrain model and readable ground collision.");
        if (movement==null || movement.length<4+SIZE*SIZE*4 || movement[0]!=SIZE || movement[1]!=0
                || movement[2]!=SIZE || movement[3]!=0)
            throw new IllegalArgumentException("This region has no 40 × 40 movement layer.");
        for(int j=0;j<SIZE;j++)for(int i=0;i<SIZE;i++) {
            int at=4+(j*SIZE+i)*4;
            initial.ground[j][i]=MapPainter.terrainOf(movement[at]&255,movement[at+1]&255,
                movement[at+2]&255,movement[at+3]&255);
        }
        PaintedHeights.seedHeightsFromCollision(collision,movement,initial.level);
        floor=PaintedHeights.sampleBaseY(collision);
    }

    private byte[] file(int index) { return ContainerBytes.subfile(original,index); }

    public MapLayout layout(){return initial.copy();}
    public float groundY(int col,int row){return floor[row][col];}

    public void check() throws IOException {
        if (Workspace.session()!=source || !loaded.isOpen() || loaded.index()!=zone ||
            loaded.open().header.mapmatrixID!=matrix || !Arrays.equals(originalMatrix,read(ArchiveType.MAP_MATRIX,matrix))
            || !Arrays.equals(original,read(ArchiveType.FIELD_DATA,region)))
            throw new IllegalStateException("The destination or its terrain has changed. Reopen Elevation.");
    }

    private boolean[][] mask(MapLayout design) {
        if (!design.objects.isEmpty()) throw new IllegalArgumentException("Use Terrain to place buildings.");
        boolean[][] changed=new boolean[SIZE][SIZE];
        for(int j=0;j<SIZE;j++)for(int i=0;i<SIZE;i++) {
            TilePalette old=initial.ground[j][i], next=design.ground[j][i];
            if (old==next && initial.level[j][i]==design.level[j][i]) continue;
            if (old==TilePalette.TALL_GRASS || next==TilePalette.TALL_GRASS)
                throw new IllegalArgumentException("Encounter grass uses separate 3D geometry. Leave it in place while editing the floor.");
            if (old==next && (!old.floor || Float.isNaN(floor[j][i])))
                throw new IllegalArgumentException("No movable ground at "+i+", "+j+". Choose terrain for this tile first.");
            changed[j][i]=true;
        }
        return changed;
    }

    public RegionFactory.BlankContent preview(MapLayout design, Map<Integer,Set<String>> materials) throws IOException {
        check();
        if (!initial.same(design)) MapPainter.checkLayout(design.ground,design.level,design.objects);
        RegionFactory.BlankContent result=build(design,mask(design),materials);
        result.tallGrass=file(5);
        if(result.tallGrass==null)result.tallGrass=new byte[0];
        return result;
    }

    RegionFactory.BlankContent build(MapLayout design, boolean[][] touched, Map<Integer,Set<String>> materials) {
        byte[] movement=file(0);
        boolean changed=!initial.same(design);
        byte[] model=changed ? MapPainter.importBrushMaterials(file(1),design.ground,touched,materials) : file(1);
        RegionFactory.BlankContent result=PaintedRegionBuilder.buildComposite(source,model,file(2),movement,
            design.ground,design.level,PaintedHeights.noRamps(),touched,TerrainLighting.daytime(),false);
        // A walkable surface can have extra game-specific encounter flags or script attributes.
        // A pure height change must never replace its tuple with a generic brush's four bytes.
        for(int j=0;j<SIZE;j++)for(int i=0;i<SIZE;i++)if(initial.ground[j][i]==design.ground[j][i]){
            int at=4+4*(j*SIZE+i);
            System.arraycopy(movement,at,result.tilemap,at,4);
        }
        if (changed) MapPainter.checkCompiledRegion(result);
        return result;
    }

    public String compile(MapLayout design, MapPainter.Host host) throws Exception {
        check();
        if (initial.same(design)) throw new IllegalStateException("No changes to apply.");
        MapLayout copy=design.copy();
        return MapPainter.compileElevation(loaded,this,copy,mask(copy),host);
    }
}
