package ctrmap.tests;

import ctrmap.LoadedZone;
import ctrmap.formats.zone.WorldGrid;
import ctrmap.formats.zone.Zone;
import ctrmap.formats.zone.ZoneEntities;
import ctrmap.formats.zone.ZoneEntities.*;
import ctrmap.humaninterface.MapEventOps;
import ctrmap.humaninterface.MapEventOps.Entry;
import ctrmap.humaninterface.MapEventOps.Kind;
import ctrmap.humaninterface.UndoHistory;
import ctrmap.humaninterface.TileMapPanel;
import ctrmap.humaninterface.NPCEditForm;
import ctrmap.humaninterface.ZoneDocuments;
import java.awt.Point;
import java.util.Arrays;

public final class MapEventsTest {
    private static int checks;
    private static void check(boolean result,String error){
        checks++;
        if(!result)throw new AssertionError(error);
    }
    private static void refused(Runnable operation,String error){
        try{operation.run();}catch(IllegalArgumentException|IllegalStateException expected){checks++;return;}
        throw new AssertionError(error);
    }
    private static Entry entry(ZoneEntities data,Kind kind,int index){
        for(Entry row:MapEventOps.entries(data))
            if(row.kind==kind && row.index==index)return row;
        throw new AssertionError("Missing "+kind+" "+index);
    }
    public static void main(String[] args) throws Exception {
        ZoneEntities data=EditorBench.emptyEntities();
        Zone original=(Zone)RenderLoopTest.bare(Zone.class);
        original.entities=EditorBench.emptyEntities();
        Zone appended=(Zone)RenderLoopTest.bare(Zone.class);
        appended.entities=data;
        LoadedZone owner=new LoadedZone();
        Zone[] zones=new Zone[538];
        Arrays.fill(zones,original);zones[537]=appended;
        owner.table(zones);owner.open(537,appended);
        int[] displays={0};
        UndoHistory history=new UndoHistory(ZoneDocuments.scope(owner,()->null),
                ZoneDocuments.entities(owner,()->displays[0]++));
        history.settle();
        NPC npc=new NPC();
        npc.script=17;npc.model=42;npc.u12=157;npc.spawnFlag=100;
        MapEventOps.place(npc,new Point(14,21),(x,y)->{
            check(x==WorldGrid.tileCentre(14) && y==WorldGrid.tileCentre(21),"Wrong ground sample");
            return 24.25f;
        });
        check(MapEventOps.apply(data,-1,npc)==0 && data.modified && npc.z3DCoordinate==24.25f,"Create NPC");
        check(history.settle() && history.undo() && data.npcs.isEmpty(),"Undo new event");
        check(history.redo() && displays[0]==2 && data.npcs.get(0).script==17,"Redo new event");
        check(original.entities.npcs.isEmpty(),"Edited a different map");
        Entry first=entry(data,Kind.NPC,0);
        NPC copy=(NPC)first.draft();
        copy.script=22;
        MapEventOps.place(copy,new Point(5,12),ZoneEntities.GroundHeight.NONE);
        check(first.script()==17 && first.tile().equals(new Point(14,21)),"Draft mutated live record");
        check(MapEventOps.apply(data,-1,copy)==1 && copy.uid==1 && copy.u12==157 && copy.z3DCoordinate==24.25f,"Append duplicate");
        refused(()->MapEventOps.apply(data,-1,copy),"Aliased NPC");
        history.settle();
        MapEventOps.remove(data,first);
        check(data.npcs.size()==1 && data.npcs.get(0).script==22 && data.npcs.get(0).uid==0,"Renumber on delete");
        refused(()->MapEventOps.remove(data,first),"Deleted an unrelated NPC with the same index");
        check(history.settle() && history.undo() && data.npcs.size()==2 && data.npcs.get(1).uid==1,"Undo delete");
        NPC edit=(NPC)entry(data,Kind.NPC,1).draft();
        edit.script=23;MapEventOps.apply(data,Kind.NPC,1,edit);
        edit=(NPC)entry(data,Kind.NPC,1).draft();edit.z3DCoordinate=Float.NaN;
        final NPC invalid=edit;
        refused(()->MapEventOps.apply(data,1,invalid),"Invalid altitude");
        Trigger a=new Trigger();a.uA=111;a.script=5;a.w=3;a.h=2;
        Trigger b=new Trigger();b.uA=111;b.script=5;b.w=3;b.h=2;
        MapEventOps.apply(data,Kind.STEP,-1,a);
        MapEventOps.apply(data,Kind.AREA,-1,b);
        Trigger moved=(Trigger)entry(data,Kind.AREA,0).draft();
        MapEventOps.place(moved,new Point(3,4),ZoneEntities.GroundHeight.NONE);
        MapEventOps.apply(data,Kind.AREA,0,moved);
        check(data.triggers1.get(0).x==0 && data.triggers2.get(0).x==3 && moved.uA==111,"Wrong trigger list");
        Prop prop=new Prop();prop.unknown2=3;prop.unknown4=99;prop.script=9;
        MapEventOps.place(prop,new Point(67,39),ZoneEntities.GroundHeight.NONE);
        MapEventOps.apply(data,Kind.OBJECT,-1,prop);
        Warp warp=new Warp();
        refused(()->MapEventOps.apply(data,Kind.WARP,-1,warp),"Unfinished door");
        MapEventOps.place(warp,new Point(0,0),ZoneEntities.GroundHeight.NONE);
        check(warp.x==9 && warp.y==9,"Warp at the first tile");
        warp.x=7;warp.targetZone=537;warp.targetWarpId=0;warp.u14=123;warp.u16=456;
        MapEventOps.place(warp,new Point(0,2),ZoneEntities.GroundHeight.NONE);
        check(warp.x==7 && warp.y==WorldGrid.tileCentre(2),"Warp lost sub-tile alignment");
        MapEventOps.apply(data,Kind.WARP,-1,warp);
        ZoneEntities read=new ZoneEntities(data.assembleData());
        check(MapEventOps.entries(read).size()==6 && read.npcs.get(1).script==23 && read.npcs.get(0).spawnFlag==100,"NPC serialization");
        check(read.warps.get(0).sameValues(warp) && read.warps.get(0).u14==123 && read.warps.get(0).u16==456,"Warp serialization");
        check(read.furniture.get(0).unknown4==99 && read.furniture.get(0).script==9 && read.furniture.get(0).x==67,"Sign serialization");
        check(read.triggers2.get(0).uA==111 && read.triggers2.get(0).y==4 && read.triggers1.get(0).w==3,"Trigger serialization");
        for(Kind kind:Kind.values()) {
            final Entry row=entry(read,kind,0);
            int start=kind==Kind.NPC?2:1;
            for(int i=start;i<255;i++)MapEventOps.apply(read,kind,-1,row.draft());
            refused(()->MapEventOps.apply(read,kind,-1,row.draft()),"Exceeded binary count for "+kind);
        }
        // Refreshing the NPC editor rebinds its ground lookup. It must not
        // record a phantom edit over the redo stack when the manager refreshes.
        TileMapPanel map=(TileMapPanel)RenderLoopTest.bare(TileMapPanel.class);
        javax.swing.SwingUtilities.invokeAndWait(()->{
            NPCEditForm form=new NPCEditForm(owner,EditorBench.TOOLS,EditorBench.REDRAW,EditorBench.NAVI,
                    EditorBench.CENTRE,EditorBench.SAVER,EditorBench.SAVER,map,pane->{},history);
            form.loadFromEntities(data,null);
            history.settle();
            MapEventOps.apply(data,-1,new NPC());
            history.settle();
            check(history.undo() && history.canRedo(),"Undo after attaching the NPC view");
            form.loadFromEntities(data,null);
            check(!history.settle() && history.redo() && data.npcs.size()==3,"Refreshing cleared Redo");
        });
        owner.open(0,original);history.settle();
        check(!history.canUndo() && original.entities.npcs.isEmpty(),"Old history leaked to another map");
        System.out.println("MapEventsTest passed "+checks+" checks.");
    }
}
