package ctrmap.humaninterface;

import ctrmap.LoadedZone;
import ctrmap.ScriptFlags;
import ctrmap.Ui;
import ctrmap.Workspace;
import ctrmap.WorkspaceSession;
import ctrmap.formats.scripts.*;
import ctrmap.formats.scripts.EventSequence.Op;
import ctrmap.formats.scripts.EventSequence.Step;
import ctrmap.formats.text.GFMessageFile;
import ctrmap.formats.zone.Zone;
import ctrmap.formats.zone.ZoneEntities;
import ctrmap.gamedef.ArchiveType;
import ctrmap.gamedef.GameType;
import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import static ctrmap.humaninterface.EditorDesk.*;

/** Visual editing of local field script cases with a live event binding. */
public final class EventScripts extends JPanel {
    private final LoadedZone maps;
    private final ScriptEditor raw;
    private final UndoHistory history;
    private final WorkspaceSession session=Workspace.session();
    private final int mapId;
    private final GFLPawnScript original;
    private final boolean supportsBP;
    private final JComboBox<Event> events=new JComboBox<>();
    private final DefaultListModel<Step> model=new DefaultListModel<>();
    private final JList<Step> rows=new JList<>(model);
    private final JLabel info=label(" ",12,false,MUTED);
    private final JLabel validation=label(" ",12,false,TEAL);
    private final JButton apply=button("Compile & assign",this::commit);
    private Event selected;
    private File storyFile;
    private byte[] storedText;
    private GFMessageFile story;
    private boolean dirty,applied;
    private ScriptFlags flagUse;
    private GauntletScriptWizard.WorkUsage workUse;

    public static boolean edit(Component parent,LoadedZone loadedZone,ScriptEditor scripts,UndoHistory history,Object target){
        try{
            if(loadedZone==null||!loadedZone.isOpen()||loadedZone.open().game()!=GameType.ORAS)
                throw new IllegalArgumentException("Open an ORAS map first.");
            if(scripts!=null&&scripts.editData)throw new IllegalArgumentException("Commit or close the raw script data editor first.");
            EventScripts d=new EventScripts(loadedZone,scripts,history,target);
            do{
                Ui.formOption(parent,d,"Porymap3D   /   Event scripts",JOptionPane.DEFAULT_OPTION,
                        JOptionPane.PLAIN_MESSAGE,new Object[]{"Cancel",d.apply},null);
            }while(!d.applied&&d.dirty&&!Ui.form(parent,"Discard the changes to this event?","Discard commands?"));
            return d.applied;
        }catch(IOException|RuntimeException ex){
            Ui.message(parent,ctrmap.util.Bytes.reason(ex),"Event scripts",JOptionPane.WARNING_MESSAGE);
            return false;
        }
    }

    private static final class Event {
        final String name;
        final Object target;
        Event(String name,Object target){this.name=name;this.target=target;}
        @Override public String toString(){return name+"    •    Script "+EventSequence.scriptId(target);}
    }

    private EventScripts(LoadedZone loaded,ScriptEditor scripts,UndoHistory undo,Object target) throws IOException {
        super(new BorderLayout());
        this.maps=loaded;this.raw=scripts;this.history=Objects.requireNonNull(undo);
        mapId=maps.index();
        Zone z=maps.open();
        original=z.s;
        original.decompressThis();
        supportsBP=FacilityScriptWizard.supportsBattlePoints(mapId,z);
        if(ZoneScriptAnalyzer.findDispatch(original)==null)throw new IOException("The field script has no supported local dispatch table.");
        if(Workspace.getStoryTextGARC()!=null){
            storyFile=Workspace.getWorkspaceFile(ArchiveType.STORYTEXT,z.header.textID);
            if(storyFile!=null&&storyFile.isFile()){
                storedText=Files.readAllBytes(storyFile.toPath());
                story=new GFMessageFile(storedText);
            }
        }
        ZoneEntities entities=z.entities;
        for(ZoneEntities.NPC n:entities.npcs)addEvent("NPC "+n.uid,n,n.xTile,n.yTile);
        for(int i=0;i<entities.furniture.size();i++){
            ZoneEntities.Prop p=entities.furniture.get(i);
            addEvent("Object "+i,p,p.x,p.y);
        }
        triggers("Trigger 1   ID",entities.triggers1);
        triggers("Trigger 2   ID",entities.triggers2);
        if(events.getItemCount()==0)
            throw new IOException("Add a person, object or trigger in Events first. Warps use their destination settings.");
        if(target!=null){
            Event chosen=null;
            for(int i=0;i<events.getItemCount();i++)if(events.getItemAt(i).target==target)chosen=events.getItemAt(i);
            if(chosen==null)throw new IOException("Select a person, object or trigger on the open map.");
            events.setSelectedItem(chosen);
        }
        JPanel header=new JPanel(new BorderLayout(18,0));
        header.setBackground(INK);header.setBorder(new EmptyBorder(12,16,12,16));
        header.add(label("Event scripts",19,true,Color.WHITE),BorderLayout.WEST);
        header.add(label("ORAS    /    Map "+mapId+"    /    Story "+z.header.textID,12,true,new Color(0x97ead5)),BorderLayout.CENTER);
        events.setPreferredSize(new Dimension(315,31));
        header.add(events,BorderLayout.EAST);
        add(header,BorderLayout.NORTH);

        JPanel main=new JPanel(new BorderLayout(12,8));
        main.setBorder(new EmptyBorder(14,16,4,16));
        main.add(info,BorderLayout.NORTH);
        JPanel palette=new JPanel(new GridLayout(0,1,0,5));
        palette.add(label("INSERT COMMAND",12,true,TEAL));
        for(Op op:Op.values()){
            if(op==Op.BP&&!supportsBP)continue;
            JButton add=button(op.toString(),()->insert(op));
            add.setHorizontalAlignment(SwingConstants.LEFT);
            palette.add(add);
        }
        JPanel left=new JPanel(new BorderLayout());
        left.setPreferredSize(new Dimension(190,400));
        left.add(palette,BorderLayout.CENTER);
        main.add(left,BorderLayout.WEST);
        rows.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        rows.setFixedCellHeight(34);
        rows.setSelectionBackground(new Color(0xd7f4ed));
        rows.setSelectionForeground(INK);
        rows.addMouseListener(new MouseAdapter(){
            @Override public void mouseClicked(MouseEvent e){if(e.getClickCount()==2)editRow();}
        });
        rows.setCellRenderer(new DefaultListCellRenderer(){
            @Override public Component getListCellRendererComponent(JList<?> list,Object val,int i,boolean sel,boolean focus){
                JLabel row=(JLabel)super.getListCellRendererComponent(list,val,i,sel,focus);
                int level=0;
                for(int j=0;j<i;j++){
                    Op op=model.get(j).op;
                    if(op.branch())level++;
                    else if(op==Op.END)level=Math.max(0,level-1);
                }
                Op op=((Step)val).op;
                if(op==Op.END||op==Op.ELSE)level=Math.max(0,level-1);
                row.setBorder(new EmptyBorder(0,10+level*19,0,6));
                row.setText(String.format(Locale.ROOT,"%02d     %s",i+1,val));
                row.setForeground(op.branch()||op==Op.END||op==Op.ELSE?TEAL:INK);
                row.setToolTipText(row.getText());
                return row;
            }
        });
        JPanel sequence=new JPanel(new BorderLayout(0,6));
        sequence.add(label("COMMANDS    /    Insert after the selected row",12,true,TEAL),BorderLayout.NORTH);
        sequence.add(new JScrollPane(rows),BorderLayout.CENTER);
        JPanel tools=new JPanel(new FlowLayout(FlowLayout.LEFT,4,0));
        tools.add(button("Edit",this::editRow));
        tools.add(button("Up",()->move(-1)));
        tools.add(button("Down",()->move(1)));
        tools.add(button("Duplicate",this::duplicate));
        tools.add(button("Delete",this::delete));
        tools.add(button("Reset",()->{if(discard())load(selected);}));
        sequence.add(tools,BorderLayout.SOUTH);
        main.add(sequence,BorderLayout.CENTER);
        add(main,BorderLayout.CENTER);
        JPanel bottom=new JPanel(new BorderLayout(8,7));
        bottom.setBorder(new EmptyBorder(9,16,12,16));
        bottom.add(validation,BorderLayout.NORTH);
        bottom.add(label("Creates a new local case. Existing cases stay available. Save the map after assigning.",12,false,MUTED),BorderLayout.CENTER);
        apply.setBackground(TEAL);apply.setForeground(Color.WHITE);
        add(bottom,BorderLayout.SOUTH);
        load((Event)events.getSelectedItem());
        events.addActionListener(e->{
            Event next=(Event)events.getSelectedItem();
            if(next==selected)return;
            if(discard())load(next);else events.setSelectedItem(selected);
        });
        Rectangle screen=GraphicsEnvironment.isHeadless()?new Rectangle(940,680):
                GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        setPreferredSize(new Dimension(Math.min(912,screen.width-50),Math.min(560,screen.height-114)));
    }

    private void triggers(String name,List<ZoneEntities.Trigger> list){
        for(int i=0;i<list.size();i++){
            ZoneEntities.Trigger t=list.get(i);
            addEvent(name+" "+i,t,t.x,t.y);
        }
    }
    private void addEvent(String title,Object target,int x,int y){
        events.addItem(new Event(title+"    ("+x+", "+y+")",target));
    }
    private static JButton button(String title,Runnable operation){
        JButton b=new JButton(title);b.addActionListener(e->operation.run());return b;
    }
    private boolean ok(String title,Object message){
        return Ui.form(this,message,title);
    }
    private boolean discard(){return !dirty||ok("Discard commands?","Discard the changes to this event?");}
    private void load(Event event){
        selected=event;
        model.clear();
        int id=EventSequence.scriptId(event.target);
        List<Step> code=EventSequence.read(original,id,story);
        if(code!=null){
            for(Step step:code)model.addElement(step);
            info.setText("Loaded local script "+id+". Double-click a command to change its arguments.");
        }else{
            info.setText(id==0?"Choose a command to start this event. Conditions include an End branch.":
                "Script "+id+" has no visual sequence. Add commands to replace this event’s link or use Scripts for the original code.");
        }
        dirty=false;
        refresh();
    }
    private List<Step> commands(){return Collections.list(model.elements());}
    private void refresh(){
        boolean valid=false;
        String msg;
        try{
            List<Step> code=commands();
            if(!supportsBP)for(Step step:code)if(step.op==Op.BP)
                throw new IllegalArgumentException(FacilityScriptWizard.BP_UNAVAILABLE);
            int lines=EventSequence.validate(code).size();
            valid=lines==0||story!=null;
            msg=valid?(model.size()+(model.size()==1?" command":" commands")+"    •    "+lines+
                    (lines==1?" new text line":" new text lines")+"    •    Branches balanced"):"Dialogue requires the map’s story text archive.";
        }catch(RuntimeException ex){msg=ctrmap.util.Bytes.reason(ex);}
        validation.setText(msg);validation.setToolTipText(msg);
        validation.setForeground(valid?TEAL:MUTED);
        Ui.offer(apply,!valid?msg:dirty?null:"Edit this event before assigning a new script.");
    }
    private void changed(int i){
        if(i>=0){rows.setSelectedIndex(i);rows.ensureIndexIsVisible(i);}
        dirty=true;
        refresh();
    }
    private void insert(Op op){
        Step s=ask(new Step(op,0,0,null),true);
        if(s==null)return;
        int at=rows.getSelectedIndex()<0?model.size():rows.getSelectedIndex()+1;
        model.add(at,s);
        if(op.branch())model.add(at+1,new Step(Op.END,0,0,null));
        changed(at);
    }
    private void editRow(){
        int i=rows.getSelectedIndex();if(i<0)return;
        Step c=model.get(i);
        if(c.op==Op.ELSE||c.op==Op.END)return;
        Step result=ask(c,false);
        if(result!=null){model.set(i,result);changed(i);}
    }
    private void duplicate(){
        int i=rows.getSelectedIndex();if(i<0)return;
        model.add(i+1,model.get(i));changed(i+1);
    }
    private void move(int delta){
        int i=rows.getSelectedIndex(),j=i+delta;
        if(i<0||j<0||j>=model.size())return;
        Step a=model.get(i);model.set(i,model.get(j));model.set(j,a);changed(j);
    }
    private void delete(){
        int i=rows.getSelectedIndex();if(i<0)return;
        model.remove(i);changed(Math.min(i,model.size()-1));
    }

    private static JSpinner number(int initial,int min,int max){
        JSpinner field=new JSpinner(new SpinnerNumberModel(initial,min,max,1));
        field.setEditor(new JSpinner.NumberEditor(field,"0"));
        return field;
    }

    private Step ask(Step c,boolean fresh){
        Op op=c.op;
        if(op==Op.BP&&!supportsBP){
            Ui.message(this,FacilityScriptWizard.BP_UNAVAILABLE,"Battle Points",JOptionPane.WARNING_MESSAGE);
            return null;
        }
        if(op==Op.ELSE||op==Op.END)return c;
        if(op==Op.MESSAGE){
            JTextArea text=new JTextArea(c.text,5,36);
            text.setWrapStyleWord(true);
            text.setLineWrap(true);
            return ok(op.toString(),new Object[]{"Message",new JScrollPane(text),
                    "Use Enter for a new line. Keep each line short enough for the game."})
                    ?Step.message(text.getText()):null;
        }
        boolean isFlag=op==Op.FLAG||op==Op.IF_FLAG;
        boolean isWork=op==Op.VARIABLE||op==Op.IF_VARIABLE;
        List<Object> fields=new ArrayList<>();
        int min=isWork?GauntletScriptWizard.SAVE_WORK_FIRST:1;
        int max=isWork?GauntletScriptWizard.SAVE_WORK_LAST:
            isFlag?3080:op==Op.ITEM?NpcTemplates.ITEM_ID_MAX:op==Op.BATTLE?NpcTemplates.TRAINER_ID_MAX:9999;
        int initial=fresh?(isWork?GauntletScriptWizard.DEFAULT_STREAK_WORK:min):c.id;
        JSpinner id=number(initial,min,max);
        IdChooser chooser=null;
        if(op==Op.ITEM||op==Op.BATTLE){
            int file=op==Op.ITEM?NpcTemplates.gametextItemNames(Workspace.profile()):
                    NpcTemplates.gametextTrainerNames(Workspace.profile());
            List<String> names=NPCEditForm.loadGameTextNames(file);
            chooser=new IdChooser(names,max,initial);
            fields.add((op==Op.ITEM?"Item":"Trainer")+(names!=null?"   /   Search by name or ID":" number"));
            fields.add(chooser);
        }else{
            fields.add((isWork?"Save variable":isFlag?"Event flag":"Battle Points")+"  ("+min+"–"+max+")");
            fields.add(id);
        }
        JSpinner value=null;
        JCheckBox on=null;
        if(isFlag){
            on=new JCheckBox("ON",fresh||c.value==1);
            fields.add(on);
        }else if(isWork||op==Op.ITEM){
            int first=isWork?0:1;
            value=number(fresh?first:c.value,first,isWork?32767:99);
            fields.add(isWork?"Value  (0–32767)":"Quantity  (1–99)");
            fields.add(value);
        }
        if(isFlag||isWork){
            fields.add(suggest(id,isFlag));
            fields.add("Flags and variables are shared across maps in the player's save.");
            fields.add("The game may also use IDs that do not appear in map scripts.");
        }
        if(op==Op.BATTLE)fields.add("Enter commands for a win. Add Else for a loss.");
        while(ok(op.toString(),fields.toArray())){
            try{
                id.commitEdit();
                if(value!=null)value.commitEdit();
                int choice=chooser==null?(Integer)id.getValue():chooser.getId();
                if(choice<min){
                    Ui.message(this,"Select a result first.",op.toString(),JOptionPane.WARNING_MESSAGE);
                    continue;
                }
                return new Step(op,choice,on!=null?(on.isSelected()?1:0):
                        value!=null?(Integer)value.getValue():0,null);
            }catch(java.text.ParseException invalid){
                Ui.message(this,"Enter a whole number in the indicated range.",op.toString(),JOptionPane.WARNING_MESSAGE);
            }
        }
        return null;
    }

    private JButton suggest(JSpinner id,boolean flag){
        String title=flag?"Event flag":"Save variable";
        JButton scan=new JButton("Find an ID absent from saved map scripts");
        scan.addActionListener(e->{
            Ui.offer(scan,"Reading saved map scripts…");
            scan.setText("Reading saved map scripts…");
            new SwingWorker<Integer,Void>(){
                @Override protected Integer doInBackground()throws IOException{
                    if(flag){
                        if(flagUse==null)flagUse=ScriptFlags.of(session);
                        return flagUse.suggestion();
                    }
                    if(workUse==null){
                        int count=ctrmap.ZoneTables.zoneCount(session.archive(ArchiveType.ZONE_DATA),session.profile());
                        workUse=GauntletScriptWizard.workUsage(i->PawnClosure.zoneScript(session,i),count);
                    }
                    if(!workUse.unread.isEmpty())throw new IOException("Some saved scripts could not be read.");
                    return workUse.nextFree(GauntletScriptWizard.DEFAULT_STREAK_WORK);
                }
                @Override protected void done(){
                    if(!scan.isShowing())return;
                    scan.setText("Find an ID absent from saved map scripts");
                    Ui.offer(scan,null);
                    try{
                        int suggestion=get();
                        if(suggestion<1||flag&&suggestion>3080)throw new IOException("No suggestion available.");
                        id.setValue(suggestion);
                    }catch(Exception ex){
                        Ui.message(scan,ctrmap.util.Bytes.reason(ex),title,JOptionPane.WARNING_MESSAGE);
                    }
                }
            }.execute();
        });
        return scan;
    }

    private void commit(){
        try{
            if(!maps.isOpen()||maps.index()!=mapId||maps.open().s!=original||session!=Workspace.session())
                throw new IOException("The map changed. Reopen the event scripts editor.");
            List<Step> code=commands();
            boolean hasText=!EventSequence.validate(code).isEmpty();
            if(hasText&&(storedText==null||!Arrays.equals(storedText,Files.readAllBytes(storyFile.toPath()))))
                throw new IOException("The map's story text changed. Reopen the event scripts editor.");
            int before=EventSequence.scriptId(selected.target);
            List<String> prompt=new ArrayList<>();
            prompt.add("Assign a new local script to "+selected.name+" on map "+mapId+"?");
            if(before!=0)prompt.add("This replaces its link to script "+before+". The old script stays intact.");
            if(hasText)prompt.add("New dialogue is appended to story file "+maps.open().header.textID+".");
            for(Step step:code)if(step.op==Op.FLAG||step.op==Op.VARIABLE){
                prompt.add("Flags and variables affect the entire save and can change story progress.");
                break;
            }
            if(!ok("Compile & assign",prompt.toArray()))return;
            GFLPawnScript donor=hasText&&ZoneScriptAnalyzer.findMsgWrapper(original)==null
                    ?MsgWrapperInjector.donorFrom(session):null;
            GFLPawnScript itemDonor=null;
            for(Step step:code)if(step.op==Op.ITEM&&ZoneScriptAnalyzer.findGiveWrapper(original)==null){
                itemDonor=GiveWrapperInjector.donorFrom(session);
                break;
            }
            history.settle();
            int assigned=EventSequence.install(maps.open(),mapId,selected.target,code,story,donor,itemDonor,
                    (id,text)->history.write(ZoneDocuments.file(storyFile,"story text "+id,session,()->{}),text.write()));
            applied=true;
            history.settle();
            if(raw!=null){
                raw.loadScript(maps.open().s);
                raw.focusCase(assigned);
            }
        }catch(IOException|RuntimeException ex){
            String prefix=applied?"The script was assigned but the editor could not refresh.\n":"";
            Ui.message(this,prefix+ctrmap.util.Bytes.reason(ex),"Event scripts",JOptionPane.WARNING_MESSAGE);
        }
        if(applied){
            JOptionPane pane=(JOptionPane)SwingUtilities.getAncestorOfClass(JOptionPane.class,this);
            if(pane!=null)pane.setValue(apply);
        }
    }
}
