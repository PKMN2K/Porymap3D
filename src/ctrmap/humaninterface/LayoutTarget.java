package ctrmap.humaninterface;

import ctrmap.ElevationEdit;
import ctrmap.LoadedZone;
import ctrmap.MapLayout;
import ctrmap.MapPainter;
import ctrmap.Workspace;
import ctrmap.WorkspaceSession;
import ctrmap.formats.containers.AD;
import ctrmap.formats.containers.GR;
import ctrmap.formats.h3d.BCHFile;
import ctrmap.formats.h3d.BchMapModel;
import ctrmap.formats.h3d.RegionFactory;
import ctrmap.formats.h3d.texturing.H3DTexture;
import ctrmap.formats.gfcollision.GfColl;
import ctrmap.formats.zone.WorldGrid;
import ctrmap.formats.zone.ZoneEntities;
import ctrmap.gamedef.ArchiveType;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.swing.BorderFactory;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.SwingConstants;
import javax.swing.SwingWorker;

/** A transient preview and compile destination. A .p3l can never choose its own target. */
final class LayoutTarget {
    final int zone, region;
    final ElevationEdit elevation;
    final String label;
    final List<Anchor> anchors;
    private final LoadedZone loaded;
    private final WorkspaceSession session;
    private final PaintForm painter;

    LayoutTarget(LoadedZone loaded, PaintForm painter) {
        this(loaded,painter,null);
    }

    LayoutTarget(LoadedZone loaded, PaintForm painter, ElevationEdit elevation) {
        this.elevation=elevation;
        this.painter = painter;
        this.loaded = loaded;
        this.session = Workspace.session();
        zone = loaded.index();
        int[] cell = elevation==null ? MapPainter.firstRegionCell(loaded)
            : new int[]{elevation.region,elevation.x,elevation.y};
        if (cell==null) throw new IllegalStateException("This map has no terrain region.");
        region = cell[0];
        label = "Zone " + zone + "   ·   Region " + region + "   ·   Cell " + cell[1] + ", " + cell[2];
        anchors = anchorsIn(loaded.open().entities, cell[1], cell[2]);
    }

    /** Markers belong to the destination, never to the saved design. */
    static final class Anchor {
        final int x, y, id;
        final boolean warp;

        Anchor(int x, int y, int id, boolean warp) {
            this.x=x;
            this.y=y;
            this.id=id;
            this.warp=warp;
        }
    }

    static List<Anchor> anchorsIn(ZoneEntities entities, int cellX, int cellY) {
        if (entities==null) return Collections.emptyList();
        List<Anchor> result = new ArrayList<>();
        int left=cellX*MapLayout.SIZE, top=cellY*MapLayout.SIZE;
        // The warp editor identifies a warp by its index and uses world-unit
        // centres. NPCs carry a UID and already use absolute tile numbers.
        for (int i=0; i<entities.warps.size(); i++) {
            ZoneEntities.Warp w = entities.warps.get(i);
            result.add(new Anchor(Math.round(WorldGrid.tileOfCentre(w.x))-left,
                Math.round(WorldGrid.tileOfCentre(w.y))-top, i, true));
        }
        for (ZoneEntities.NPC npc : entities.npcs)
            result.add(new Anchor(npc.xTile-left, npc.yTile-top, npc.uid, false));
        result.removeIf(a -> a.x<0 || a.y<0 || a.x>=MapLayout.SIZE || a.y>=MapLayout.SIZE);
        return Collections.unmodifiableList(result);
    }

    private void check() {
        if (session==null || Workspace.session()!=session || !loaded.isOpen() || loaded.index()!=zone)
            throw new IllegalStateException("The active zone changed. Reopen the designer.");
        if (elevation!=null) return; // The elevation snapshot verifies matrix, region and source before preview or commit.
        int[] cell = MapPainter.firstRegionCell(loaded);
        if (cell==null || cell[0]!=region) throw new IllegalStateException("The destination region changed. Reopen the designer.");
    }

    boolean compile(MapLayout layout) throws Exception {
        check();
        return painter.compileDesign(layout, zone, region, elevation);
    }

    /** Build from the same model and donor textures as the writer, entirely in memory. */
    static final class Scene {
        final List<H3DTexture> textures = new ArrayList<>();
        final byte[] model, grass;
        final String stats;
        Scene(MapLayout design, int region, int area) throws Exception {
            this(design,region,area,null);
        }
        Scene(MapLayout design, int region, int area, ElevationEdit elevation) throws Exception {
            GR gr = new GR(Workspace.getWorkspaceFile(ArchiveType.FIELD_DATA,region),Workspace.session());
            Map<Integer,Set<String>> imports = new LinkedHashMap<>();
            RegionFactory.BlankContent built = elevation==null
                ? MapPainter.buildLayout(gr.getFile(1),design.ground,design.level,design.objects,imports)
                : elevation.preview(design,imports);
            model=built.model;
            grass=built.tallGrass;
            BchMapModel bch=new BchMapModel(model);
            int tris=0;
            for (int i=0; i<bch.meshCount; i++) tris+=bch.getTriangles(i).length/3;
            if (ctrmap.formats.h3d.BchSections.hasMagic(grass)) {
                BchMapModel blades=new BchMapModel(grass);
                for (int i=0; i<blades.meshCount; i++) tris+=blades.getTriangles(i).length/3;
            }
            stats = String.format("%,d model triangles      %,d collision triangles      1,600 movement tiles",
                tris, new GfColl(built.collision).uniqueTris.size());
            if (!GlSupport.available()) return;
            for (int id:imports.keySet()) {
                for (H3DTexture t:BuildingPaletteDialog.donorTextures(id))
                    if (imports.get(id).contains(t.textureName)) textures.add(t);
            }
            // Existing textures in the live area take priority over imported names.
            AD ad = new AD(Workspace.getWorkspaceFile(ArchiveType.AREA_DATA,area),Workspace.session());
            for (int idx:new int[]{1,11}) {
                byte[] pack=ad.getFile(idx);
                if (pack.length>0x44) textures.addAll(new BCHFile(pack).textures);
            }
        }
    }

    void preview(JDialog owner, MapLayout design) {
        check();
        final int area = loaded.open().header.areadataID;
        final JDialog dlg = new JDialog(owner,"Compiled 3D preview   ·   " + label,true);
        dlg.setDefaultCloseOperation(JDialog.DO_NOTHING_ON_CLOSE);
        dlg.add(new JLabel("Building terrain, collision and objects…",SwingConstants.CENTER));
        dlg.setSize(420,130);
        dlg.setLocationRelativeTo(owner);
        // Probe GL on the event thread before the worker consults the cached result.
        boolean render=GlSupport.available();
        SwingWorker<Scene,Void> task = new SwingWorker<Scene,Void>() {
            @Override protected Scene doInBackground() throws Exception { return new Scene(design,region,area,elevation); }
            @Override protected void done() { dlg.dispose(); }
        };
        task.execute();
        dlg.setVisible(true);
        MapPreview3D view=null;
        try {
            Scene scene=task.get();
            if (!render) {
                JOptionPane.showMessageDialog(owner,scene.stats+"\n3D rendering needs OpenGL 2. You can still compile this layout.",
                    "Verified terrain",JOptionPane.INFORMATION_MESSAGE);
                return;
            }
            view=new MapPreview3D();
            if (!view.setRegion(scene.model,scene.grass,scene.textures)) throw new IllegalStateException("Cannot decode the compiled terrain.");
            JDialog result = new JDialog(owner,"Compiled 3D preview   ·   " + label,true);
            result.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
            result.add(view);
            JLabel info = new JLabel("Drag to orbit    ·    Scroll to zoom           " + scene.stats);
            info.setBorder(BorderFactory.createEmptyBorder(10,14,10,14));
            result.add(info,BorderLayout.SOUTH);
            result.setSize(new Dimension(Math.min(owner.getWidth(),1050),Math.min(owner.getHeight(),800)));
            result.setLocationRelativeTo(owner);
            result.setVisible(true);
        } catch (Exception | LinkageError ex) {
            Throwable cause=ex.getCause()==null ? ex : ex.getCause();
            JOptionPane.showMessageDialog(owner,cause.toString(),"Could not preview this layout",JOptionPane.ERROR_MESSAGE);
        } finally { if (view!=null) view.stop(); }
    }
}
