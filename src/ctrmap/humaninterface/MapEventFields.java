package ctrmap.humaninterface;

import ctrmap.LoadedZone;
import ctrmap.Workspace;
import ctrmap.ZoneLinker;
import ctrmap.formats.scripts.TalkerScriptWizard;
import ctrmap.formats.scripts.ZoneScriptAnalyzer;
import ctrmap.formats.text.LocationNames;
import ctrmap.formats.zone.NpcMoveCodes;
import ctrmap.formats.zone.WarpTransitions;
import ctrmap.formats.zone.ZoneEntities;
import ctrmap.formats.zone.ZoneEntities.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.function.IntConsumer;
import javax.swing.*;
import static ctrmap.humaninterface.EditorDesk.*;

/** Edit a detached copy. No form field changes a live record on cancel. */
final class MapEventFields {
    private final LoadedZone owner;
    private final TileMapPanel map;
    private final NPCEditForm npcForm;
    private final JPanel grid=new JPanel(new GridBagLayout());
    private final List<Runnable> commit=new ArrayList<>();
    private int row;
    private final Object draft;
    private final Point original;
    private final int originalWidth,originalHeight;
    private final JSpinner x,y;
    private final boolean creating;
    private final int previousScript;
    private JCheckBox snap;
    private final Component parent;

    MapEventFields(Component parent, LoadedZone owner, TileMapPanel map, NPCEditForm npcForm, Object draft,
                   boolean creating, Point location) {
        this.parent=parent;this.owner=owner;this.map=map;this.npcForm=npcForm;
        this.draft=draft; this.creating=creating;
        original=MapEventOps.position(draft);
        originalWidth=MapEventOps.width(draft);originalHeight=MapEventOps.height(draft);
        previousScript=MapEventOps.scriptOf(draft);
        Point at=creating ? location : original;
        x=spin(at.x,0,map.width-1);y=spin(at.y,0,map.height-1);
        pair("Tile X / Y",x,y);
        if(draft instanceof NPC)npc((NPC)draft);
        else {
            JSpinner w=spin(MapEventOps.width(draft),1,32767),h=spin(MapEventOps.height(draft),1,32767);
            pair("Width / height",w,h);
            if(draft instanceof Warp){
                Warp v=(Warp)draft;
                commit.add(()->{v.w=read(w);v.h=read(h);});
                warp(v);
            }else if(draft instanceof Trigger){
                Trigger t=(Trigger)draft;
                commit.add(()->{t.w=read(w);t.h=read(h);});
                script(t.script,n->t.script=n);
                number("Condition constant",t.constant,0,65535,n->t.constant=n);
            }else{
                Prop p=(Prop)draft;
                commit.add(()->{p.w=read(w);p.h=read(h);});
                script(p.script,n->p.script=n);
                number("Interaction type",p.unknown2,0,65535,n->p.unknown2=n);
            }
        }
    }

    private void npc(NPC n){
        TreeSet<Integer> ids=new TreeSet<>();
        if(owner.open().header.npcreg!=null) ids.addAll(owner.open().header.npcreg.entries.keySet());
        for(NPC existing:owner.open().entities.npcs)ids.add(existing.model);
        if(!creating)ids.add(n.model);
        final JComboBox<Integer> model=new JComboBox<>(ids.toArray(new Integer[0]));
        if(ids.contains(n.model))model.setSelectedItem(n.model);
        field("Map model ID",model);
        commit.add(()->{
            if(model.getSelectedItem()==null)throw new IllegalArgumentException("No model is registered on this map. Use the NPC template wizard to choose one.");
            n.model=(Integer)model.getSelectedItem();
        });
        script(n.script,v->n.script=v);
        choice("Facing",new String[]{"Down","Up","Left","Right"},null,n.faceDirection,v->n.faceDirection=v);
        choice("Movement",NpcMoveCodes.movePerm1Labels(owner.open().game()),null,n.movePerm1,v->n.movePerm1=v);
        choice("Behavior",NpcMoveCodes.movePerm2Labels(owner.open().game()),NpcMoveCodes.movePerm2Raws(owner.open().game()),
            n.movePerm2,v->n.movePerm2=v);
        number("Sight range",n.sightRange,0,65535,v->n.sightRange=v);
        number("Spawn flag",n.spawnFlag,0,65535,v->n.spawnFlag=v);
        JTextField height=new JTextField(Float.toString(n.z3DCoordinate));
        snap=new JCheckBox("Use ground",creating);
        Runnable toggle=()->ctrmap.Ui.offer(height,snap.isSelected()?"Clear Use ground to set an altitude.":null);
        toggle.run();
        snap.addActionListener(e->toggle.run());
        pair("Altitude",height,snap);
        commit.add(()->{
            if(!snap.isSelected()){
                try{ n.z3DCoordinate=Float.parseFloat(height.getText().trim()); }
                catch(NumberFormatException bad){throw new IllegalArgumentException("Enter a numeric altitude.");}
                if(!Float.isFinite(n.z3DCoordinate))throw new IllegalArgumentException("Altitude must be finite.");
            }
        });
    }
    private void warp(Warp w){
        JComboBox<String> target=new JComboBox<>(),doors=new JComboBox<>();
        for(int i=0;i<owner.count();i++)target.addItem(LocationNames.zoneLabel(Workspace.session(),owner.at(i).header.parentMap,i));
        target.setSelectedIndex(w.targetZone<0 || w.targetZone>=owner.count()?-1:w.targetZone);
        field("Destination map",target);
        field("Arrival warp",doors);
        Runnable list=()->{
            int id=target.getSelectedIndex();
            doors.removeAllItems();
            if(id<0){ctrmap.Ui.offer(doors,"Choose a destination map first.");return;}
            try {
                List<Warp> options=warps(id);
                if(options!=null)for(int i=0;i<options.size();i++){
                    Point tile=MapEventOps.position(options.get(i));
                    doors.addItem(i+"   ·   Tile "+tile.x+", "+tile.y);
                }
                if(doors.getItemCount()==0) {
                    doors.addItem("No arrival warps on this map");
                    ctrmap.Ui.offer(doors,"Choose a map with an arrival warp.");
                } else {
                    ctrmap.Ui.offer(doors,null);
                    if(id==w.targetZone)doors.setSelectedIndex(w.targetWarpId>=0 && w.targetWarpId<doors.getItemCount()?w.targetWarpId:-1);
                }
            }catch(Exception ex){
                doors.removeAllItems();
                ctrmap.Ui.offer(doors,"The arrival warps could not be read.");
                ctrmap.Ui.message(parent,ctrmap.Ui.reason(ex),"Cannot read arrival warps",JOptionPane.WARNING_MESSAGE);
            }
        };
        target.addActionListener(e->list.run());
        list.run();
        commit.add(()->{
            int id=target.getSelectedIndex(),end=doors.getSelectedIndex();
            if(id<0 || end<0 || !doors.isEnabled())throw new IllegalArgumentException("Pick a destination map and an existing arrival warp.");
            try {
                List<Warp> options=warps(id);
                if(options==null || end>=options.size())throw new IllegalArgumentException("The selected arrival warp no longer exists.");
                if(options.get(end).directionality==1 && (creating || id!=w.targetZone || end!=w.targetWarpId))
                    throw new IllegalArgumentException("That warp only sends the player out. Choose one that accepts arrivals.");
            } catch(java.io.IOException ex){throw new IllegalStateException("Could not read the destination map.",ex);}
            w.targetZone=id;w.targetWarpId=end;
        });
        choice("Direction",new String[]{"Both ways","Send only","Receive only"},null,w.directionality,n->w.directionality=n);
        choice("Facing",new String[]{"Up","Down","Left","Right"},null,w.faceDirection,n->w.faceDirection=n);
        choice("Transition",WarpTransitions.labels(owner.open().game()),WarpTransitions.raws(owner.open().game()),w.transitionType,n->w.transitionType=n);
        number("Altitude",w.z,-32768,32767,n->w.z=n);
    }
    private List<Warp> warps(int index) throws java.io.IOException{
        return ZoneLinker.warpsNow(Workspace.session(),owner.index(),owner.open().entities).warps(index);
    }
    private void script(int id,IntConsumer set){
        JSpinner number=spin(id,0,65535);
        JComboBox<String> choices=new JComboBox<>();
        ScriptIdDropdown list=new ScriptIdDropdown(choices);
        list.fill(owner.open());
        choices.insertItemAt("0   ·   No commands",0);
        list.show(id);
        choices.addActionListener(e->{int selected=list.picked();if(selected>=0)number.setValue(selected);});
        number.addChangeListener(e->list.show((Integer)number.getValue()));
        field("Map scripts",choices);
        field("Script ID",number);
        commit.add(()->{
            int sid=read(number);
            if(creating || sid!=previousScript) {
                if(sid!=0 && sid<TalkerScriptWizard.ENGINE_RESERVED_MIN){
                    if(owner.open().s==null || !ZoneScriptAnalyzer.listScriptIds(owner.open().s).contains(sid))
                        throw new IllegalArgumentException("No local script "+sid+" on this map. Choose an existing script, or use ID 0 and add commands next.");
                    try{
                        String problem=npcForm.talkerMessageProblem(sid);
                        if(problem!=null)throw new IllegalArgumentException("That script can freeze the game because "+problem+". Choose another one.");
                    }catch(java.io.IOException ex){throw new IllegalStateException("Unable to validate the dialogue. "+ctrmap.Ui.reason(ex),ex);}
                }
            }
            set.accept(sid);
        });
    }
    private static JSpinner spin(int n,int min,int max){
        JSpinner s=new JSpinner(new SpinnerNumberModel(n,Math.min(min,n),Math.max(max,n),1));
        s.setEditor(new JSpinner.NumberEditor(s,"0"));return s;
    }
    private static int read(JSpinner s){
        try{s.commitEdit();}catch(java.text.ParseException ex){throw new IllegalArgumentException("Use whole numbers in the displayed range.");}
        return (Integer)s.getValue();
    }
    private void number(String key,int value,int min,int max,IntConsumer set){
        JSpinner input=spin(value,min,max);field(key,input);commit.add(()->set.accept(read(input)));
    }
    private void choice(String key,String[] labels,int[] codes,int current,IntConsumer set){
        JComboBox<String> box=new JComboBox<>(labels);
        int index=-1;
        for(int i=0;i<labels.length;i++)if((codes==null?i:codes[i])==current)index=i;
        if(index<0){index=labels.length;box.addItem("Keep value "+current);}
        box.setSelectedIndex(index);
        field(key,box);
        commit.add(()->{
            int i=box.getSelectedIndex();
            set.accept(i>=labels.length ? current : codes==null?i:codes[i]);
        });
    }
    private void pair(String key,JComponent first,JComponent second) {
        JPanel p=new JPanel(new GridLayout(1,2,6,0));
        p.add(first);p.add(second);field(key,p);
    }
    private void field(String key,JComponent component){
        GridBagConstraints c=new GridBagConstraints();
        c.insets=new Insets(3,0,3,10);c.anchor=GridBagConstraints.LINE_START;c.gridx=0;c.gridy=row++;
        grid.add(label(key,12,true,INK),c);
        c.gridx=1;c.fill=GridBagConstraints.HORIZONTAL;c.weightx=1;
        component.setPreferredSize(new Dimension(277,29));grid.add(component,c);
    }
    boolean edit(String title) {
        Object view=new Object[]{grid,draft instanceof Warp ? "Arrival points use the target map’s warp list." :
            "Use script 0 to start without commands. Add a script from Events."};
        while(ctrmap.Ui.form(parent,view,title)) {
            try {
                Point tile=new Point(read(x),read(y));
                for(Runnable change:commit)change.run();
                if(creating || !tile.equals(original) || snap!=null && snap.isSelected()
                        || originalWidth!=MapEventOps.width(draft) || originalHeight!=MapEventOps.height(draft)){
                    MapEvents.checkTile(map,tile,MapEventOps.width(draft),MapEventOps.height(draft));
                    MapEventOps.place(draft,tile,snap!=null && snap.isSelected()?MapEvents.ground(map):ZoneEntities.GroundHeight.NONE,creating);
                }
                return true;
            }catch(RuntimeException ex){ctrmap.Ui.message(parent,ctrmap.Ui.reason(ex),title,JOptionPane.WARNING_MESSAGE);}
        }
        return false;
    }
}
