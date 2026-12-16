package ctrmap.humaninterface;

import ctrmap.formats.zone.WorldGrid;
import ctrmap.formats.zone.ZoneEntities;
import ctrmap.formats.zone.ZoneEntities.NPC;
import ctrmap.formats.zone.ZoneEntities.Warp;
import ctrmap.formats.zone.ZoneEntities.Trigger;
import ctrmap.formats.zone.ZoneEntities.Prop;
import java.awt.Point;
import java.util.ArrayList;
import java.util.List;

/** The five lists belonging to one zone. Index and list, never record equality, identify a row. */
public final class MapEventOps {
    private MapEventOps() {}

    public enum Kind {
        NPC("NPC"), WARP("Warp"), STEP("Trigger 1"), AREA("Trigger 2"), OBJECT("Sign / object");
        public final String label;
        Kind(String label) { this.label=label; }
        @Override public String toString(){return label;}
        List<?> records(ZoneEntities e) {
            switch(this) {
                case NPC: return e.npcs;
                case WARP: return e.warps;
                case STEP: return e.triggers1;
                case AREA: return e.triggers2;
                default: return e.furniture;
            }
        }
        Object create() {
            switch(this) {
                case NPC: return new NPC();
                case WARP: return new Warp();
                case OBJECT: Prop p=new Prop(); p.unknown2=3; return p;
                default: return new Trigger();
            }
        }
    }

    public static final class Entry {
        public final Kind kind;
        public final int index;
        public final Object record;
        Entry(Kind kind,int index,Object value) {
            this.kind=kind; this.index=index; record=value;
        }
        void requireCurrent(ZoneEntities e) {
            List<?> list=kind.records(e);
            if(index<0 || index>=list.size() || list.get(index)!=record)
                throw new IllegalStateException("This event changed. Select it again before editing.");
        }
        public Point tile(){return position(record);}
        public int script(){return scriptOf(record);}
        public Object draft(){return FlatCopy.copy(record);}
    }

    public static List<Entry> entries(ZoneEntities entities) {
        List<Entry> answer=new ArrayList<>();
        for(Kind kind:Kind.values()) {
            List<?> list=kind.records(entities);
            for(int i=0;i<list.size();i++)answer.add(new Entry(kind,i,list.get(i)));
        }
        return answer;
    }
    static int scriptOf(Object v) {
        if(v instanceof NPC)return ((NPC)v).script;
        if(v instanceof Trigger)return ((Trigger)v).script;
        if(v instanceof Prop)return ((Prop)v).script;
        return -1;
    }
    public static Point position(Object v) {
        if(v instanceof NPC){NPC n=(NPC)v;return new Point(n.xTile,n.yTile);}
        if(v instanceof Warp){Warp w=(Warp)v;return new Point(Math.floorDiv(w.x,WorldGrid.TILE),Math.floorDiv(w.y,WorldGrid.TILE));}
        if(v instanceof Trigger){Trigger t=(Trigger)v;return new Point(t.x,t.y);}
        Prop p=(Prop)v;return new Point(p.x,p.y);
    }
    static int width(Object v){
        if(v instanceof Warp)return ((Warp)v).w;
        if(v instanceof Trigger)return ((Trigger)v).w;
        if(v instanceof Prop)return ((Prop)v).w;
        return 1;
    }
    static int height(Object v){
        if(v instanceof Warp)return ((Warp)v).h;
        if(v instanceof Trigger)return ((Trigger)v).h;
        if(v instanceof Prop)return ((Prop)v).h;
        return 1;
    }
    /** Moves a detached draft. Preserve a warp's sub-tile offset on axes that do not move. */
    public static void place(Object v,Point tile,ZoneEntities.GroundHeight ground) {
        place(v,tile,ground,false);
    }
    static void place(Object v,Point tile,ZoneEntities.GroundHeight ground,boolean creating) {
        int x=tile.x,y=tile.y;
        if(x<0 || y<0 || x>65535 || y>65535)throw new IllegalArgumentException("Select a tile on the map.");
        if(v instanceof NPC){
            NPC n=(NPC)v;n.xTile=x;n.yTile=y;
            n.setYFromColl(WorldGrid.tileCentre(x),WorldGrid.tileCentre(y),ground);
        } else if(v instanceof Warp) {
            int wx=WorldGrid.tileCentre(x),wy=WorldGrid.tileCentre(y);
            if(wx>32767 || wy>32767)throw new IllegalArgumentException("The warp exceeds the game's coordinate range.");
            Warp w=(Warp)v;
            Point old=position(w);
            if(creating || w.isUnset() || old.x!=x)w.x=wx;
            if(creating || w.isUnset() || old.y!=y)w.y=wy;
        } else if(v instanceof Trigger){Trigger t=(Trigger)v;t.x=x;t.y=y;}
        else {Prop p=(Prop)v;p.x=x;p.y=y;}
    }

    private static <T> int write(List<T> list, int index, T record) {
        if(index==-1){
            if(list.size()>=ZoneEntities.MAX_PER_KIND)
                throw new IllegalStateException("The game stores at most 255 events of each type on a map.");
            list.add(record);
            return list.size()-1;
        }
        list.set(index,record);
        return index;
    }
    /** Append a new NPC with index -1, or replace at the exact native index. */
    public static int apply(ZoneEntities e,int index,NPC n) {
        return apply(e,Kind.NPC,index,n);
    }
    public static int apply(ZoneEntities e,Kind kind,int index,Object record) {
        if(!kind.create().getClass().isInstance(record))throw new IllegalArgumentException("Mismatched event type.");
        if(index< -1 || index>=kind.records(e).size())throw new IllegalArgumentException("The requested event no longer exists.");
        List<?> records=kind.records(e);
        for(int i=0;i<records.size();i++)if(i!=index && records.get(i)==record)
            throw new IllegalArgumentException("Use a copy when duplicating an event.");
        int result;
        switch(kind) {
            case NPC:
                NPC n=(NPC)record;
                if(!Float.isFinite(n.z3DCoordinate))throw new IllegalArgumentException("NPC altitude must be finite.");
                if(e.firstMisnumberedNPC()!=-1)throw new IllegalStateException("Open the NPC editor to resolve inconsistent IDs first.");
                result=write(e.npcs,index,n); n.uid=result; break;
            case WARP:
                Warp w=(Warp)record;
                if(w.isUnset())throw new IllegalArgumentException("Choose a destination and an existing warp ID.");
                result=write(e.warps,index,w);break;
            case STEP: result=write(e.triggers1,index,(Trigger)record);break;
            case AREA: result=write(e.triggers2,index,(Trigger)record);break;
            default: result=write(e.furniture,index,(Prop)record);
        }
        e.modified=true;
        return result;
    }
    /** The caller has checked inbound links and confirmed any index changes. */
    public static void remove(ZoneEntities e,Entry entry) {
        entry.requireCurrent(e);
        if(entry.kind==Kind.NPC)e.removeNPC(entry.index);
        else entry.kind.records(e).remove(entry.index);
        e.modified=true;
    }
}
