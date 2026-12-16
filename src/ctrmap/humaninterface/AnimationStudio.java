package ctrmap.humaninterface;

import ctrmap.formats.animation.*;
import ctrmap.formats.animation.AnimationBank.Kind;
import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.prefs.Preferences;
import javax.swing.*;
import javax.swing.Timer;
import javax.swing.border.EmptyBorder;
import javax.swing.filechooser.FileNameExtensionFilter;
import static ctrmap.humaninterface.EditorDesk.*;

/** Native ORAS trainer actions. Archive edits stay separate from the map workspace. */
public final class AnimationStudio extends JDialog {
    private final Preferences prefs=Preferences.userNodeForPackage(AnimationStudio.class);
    private final Map<String,String> names=new HashMap<>();
    private final TrainerPreview view=new TrainerPreview();
    private final DefaultListModel<Slot> slots=new DefaultListModel<>();
    private final JList<Slot> actions=new JList<>(slots);
    private final JLabel source=label("Open the RomFS folder from an extracted ORAS game",12,false,new Color(0xbcd4e4));
    private final JLabel title=label("Choose a trainer to begin",17,true,INK);
    private final JLabel stats=label("Open trainer   •   Select a motion   •   Create your own action",12,false,MUTED);
    private final JLabel clock=label("0 / 0",12,true,INK);
    private final JLabel status=label("The game folder stays unchanged. Builds go to a new mod folder.",12,false,MUTED);
    private final JLabel coordinates=label("Local translation",12,true,MUTED);
    private final JLabel count=label("ACTIONS",12,true,TEAL);
    private final JComboBox<String> joints=new JComboBox<>();
    private final JComboBox<Integer> keyList=new JComboBox<>();
    private final JSpinner[] values=new JSpinner[6];
    private final JSlider slider=new JSlider(0,1,0);
    private final Deque<Edit> undo=new ArrayDeque<>(),redo=new ArrayDeque<>();
    private final JButton undoKey=btn("Undo",()->history(undo,redo));
    private final JButton redoKey=btn("Redo",()->history(redo,undo));
    private final Timer timer=new Timer(15,e -> tick());
    private final JButton play=btn("Play",this::toggle);
    private final List<JComponent> needsClip=new ArrayList<>();
    private Path folder, lastAction;
    private AnimationBank bank;
    private int selected;
    private MotionData action;
    private PoseKeys keys;
    private long started;
    private boolean changing, dirty;

    public AnimationStudio(JFrame owner,Path romfs) {
        super(owner,"Porymap3D   /   Animation Studio",true);
        folder=romfs;
        readLabels();
        title.putClientProperty("html.disable",true);
        undoKey.setEnabled(false);
        redoKey.setEnabled(false);
        bind("control Z",undoKey);
        bind("control Y",redoKey);
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter(){
            @Override public void windowClosing(WindowEvent e){stop();if(discard())dispose();}
            @Override public void windowClosed(WindowEvent e){stop();}
        });
        JPanel top=panel(new BorderLayout(14,0),INK,12);
        top.add(label("Animation Studio",18,true,Color.WHITE),BorderLayout.WEST);
        top.add(source,BorderLayout.CENTER);
        JPanel commands=row();
        commands.add(btn("Open trainer…",this::openTrainer));
        commands.add(tool("Import action…",this::importAction));
        commands.add(tool("Save action…",this::saveAction));
        JButton build=tool("Build mod…",this::build);
        build.setBackground(new Color(0x7ae0c0));
        commands.add(build);
        top.add(commands,BorderLayout.EAST);
        add(top,BorderLayout.NORTH);

        JPanel body=panel(new BorderLayout(12,0),PAPER,12);
        JPanel left=panel(new BorderLayout(0,10),Color.WHITE,10);
        left.setPreferredSize(new Dimension(245,440));
        left.add(count,BorderLayout.NORTH);
        actions.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        actions.setFixedCellHeight(33);
        actions.setSelectionBackground(new Color(0xd3f3ea));
        actions.setSelectionForeground(INK);
        actions.addListSelectionListener(e -> {
            if(changing || e.getValueIsAdjusting() || actions.getSelectedValue()==null)return;
            stop();
            int id=actions.getSelectedValue().id;
            if(selected==id)return;
            if(!discard()){selectRow(selected);return;}
            try{loadSlot(id);}catch(Exception ex){selectRow(selected);error(ex);}
        });
        JScrollPane scroll=new JScrollPane(actions);
        scroll.setBorder(null);
        left.add(scroll,BorderLayout.CENTER);
        body.add(left,BorderLayout.WEST);
        JPanel middle=new JPanel(new BorderLayout(0,10));
        JPanel caption=new JPanel(new GridLayout(2,1,0,2));
        caption.add(title);
        caption.add(stats);
        middle.add(caption,BorderLayout.NORTH);
        middle.add(view,BorderLayout.CENTER);
        view.onSelect(j -> {stop(); joints.setSelectedItem(j);});
        JPanel timeline=new JPanel(new BorderLayout(10,0));
        play.setPreferredSize(new Dimension(68,32));
        timeline.add(play,BorderLayout.WEST);
        clock.setHorizontalAlignment(SwingConstants.RIGHT);
        clock.setPreferredSize(new Dimension(88,26));
        timeline.add(clock,BorderLayout.EAST);
        timeline.add(slider,BorderLayout.CENTER);
        slider.addChangeListener(e -> {if(!changing)showFrame();});
        slider.addMouseListener(new MouseAdapter(){@Override public void mousePressed(MouseEvent e){stop();}});
        middle.add(timeline,BorderLayout.SOUTH);
        body.add(middle,BorderLayout.CENTER);
        body.add(inspector(),BorderLayout.EAST);
        add(body,BorderLayout.CENTER);
        status.setBorder(new EmptyBorder(0,16,12,16));
        add(status,BorderLayout.SOUTH);
        needsClip.add(play);
        needsClip.add(slider);
        for(JComponent c:needsClip)c.setEnabled(false);
        Rectangle screen=GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        setSize(Math.min(screen.width,1180),Math.min(screen.height,744));
        setLocationRelativeTo(owner);
        if(folder!=null)source.setText("ORAS   /   Choose Open trainer");
    }

    private JPanel inspector() {
        JPanel side=panel(new BorderLayout(),Color.WHITE,12);
        side.setPreferredSize(new Dimension(224,480));
        JPanel fields=new JPanel();
        fields.setOpaque(false);
        fields.setLayout(new BoxLayout(fields,BoxLayout.Y_AXIS));
        put(fields,label("JOINT OFFSETS",12,true,TEAL),20);
        put(fields,joints,31);
        joints.addActionListener(e->{if(!changing){refreshKeys();showFrame();}});
        needsClip.add(joints);
        for(int i=0;i<2;i++) {
            fields.add(Box.createVerticalStrut(5));
            put(fields,i==0?label("Rotation in degrees",12,true,MUTED):coordinates,20);
            for(int k=0;k<3;k++) {
                JPanel line=panel(new BorderLayout(9,0),Color.WHITE,0);
                line.add(label(new String[]{"X","Y","Z"}[k],12,true,INK),BorderLayout.WEST);
                JSpinner value=new JSpinner(new SpinnerNumberModel(0.0,-100000.0,100000.0,i==0?1.0:0.1));
                value.setEditor(new JSpinner.NumberEditor(value,"0.####"));
                ((JSpinner.DefaultEditor)value.getEditor()).getTextField().addFocusListener(new FocusAdapter(){
                    @Override public void focusGained(FocusEvent e){stop();}
                });
                line.add(value,BorderLayout.CENTER);
                needsClip.add(value);
                values[i*3+k]=value;
                put(fields,line,26);
            }
        }
        JPanel buttons=panel(new GridLayout(1,2,4,0),Color.WHITE,0);
        JButton key=tool("Set key",()->editKey(true));
        key.setBackground(TEAL);
        key.setForeground(Color.WHITE);
        buttons.add(key);
        buttons.add(tool("Remove",()->editKey(false)));
        put(fields,buttons,31);
        JPanel list=panel(new BorderLayout(8,0),Color.WHITE,0);
        list.add(label("Jump to key",12,false,MUTED),BorderLayout.WEST);
        list.add(keyList,BorderLayout.CENTER);
        put(fields,list,28);
        keyList.addActionListener(e -> {
            if(!changing && keyList.getSelectedItem()!=null){stop();slider.setValue((Integer)keyList.getSelectedItem()-1);}
        });
        JPanel history=panel(new GridLayout(1,2,4,0),Color.WHITE,0);
        history.add(undoKey);
        history.add(redoKey);
        put(fields,history,28);
        fields.add(Box.createVerticalStrut(6));
        put(fields,label("ACTION",12,true,TEAL),20);
        put(fields,tool("New from this pose…",()->duration(true)),30);
        put(fields,tool("Retime action…",()->duration(false)),30);
        put(fields,tool("Restore loaded slot",()->{if(discard())loadSlot(selected);}),30);
        JScrollPane sc=new JScrollPane(fields);
        sc.setBorder(null);
        sc.getViewport().setBackground(Color.WHITE);
        sc.getVerticalScrollBar().setUnitIncrement(20);
        side.add(sc,BorderLayout.CENTER);
        return side;
    }

    private static final class Edit {
        final String joint;
        final int frame;
        final float[] before,after;
        Edit(String name,int frame,float[] before,float[] after){
            this.joint=name;
            this.frame=frame;
            this.before=before;
            this.after=after;
        }
    }
    private void bind(String key,JButton button){
        getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(key),key);
        getRootPane().getActionMap().put(key,new AbstractAction(){
            @Override public void actionPerformed(ActionEvent event){button.doClick();}
        });
    }
    private void history(Deque<Edit> from,Deque<Edit> to){
        stop();
        if(from.isEmpty())return;
        Edit e=from.peek();
        float[] value=from==undo?e.before:e.after;
        if(value==null)keys.remove(e.joint,e.frame);
        else keys.put(e.joint,e.frame,value);
        action=keys.bake();
        to.push(from.pop());
        dirty=true;
        joints.setSelectedItem(e.joint);
        slider.setValue(e.frame);
        refreshKeys();
        showFrame();
        status.setText((from==undo?"Undid":"Redid")+" key on "+e.joint+" at frame "+(e.frame+1)+".");
    }

    private void editKey(boolean set) throws Exception {
        stop();
        int t=slider.getValue();
        String name=(String)joints.getSelectedItem();
        boolean had=keys.indices(name).contains(t);
        float[] old=keys.offset(name,t);
        if(set) {
            float[] delta=new float[6];
            for(int i=0;i<6;i++){values[i].commitEdit();delta[i]=((Number)values[i].getValue()).floatValue();}
            keys.put(name,t,delta);
        }else if(had)keys.remove(name,t);
        else {status.setText("There is no key on "+name+" at this frame.");return;}
        try{action=keys.bake();}
        catch(RuntimeException ex){if(had)keys.put(name,t,old);else keys.remove(name,t);throw ex;}
        undo.push(new Edit(name,t,had?old:null,set?keys.offset(name,t):null));
        redo.clear();
        dirty=true;
        refreshKeys();
        showFrame();
        status.setText((set?"Set":"Removed")+" a key on "+name+" at frame "+(t+1)+". Offsets ease between keys.");
    }

    private void refreshKeys() {
        changing=true;
        keyList.removeAllItems();
        undoKey.setEnabled(!undo.isEmpty());
        redoKey.setEnabled(!redo.isEmpty());
        Hashtable<Integer,JLabel> markers=new Hashtable<>();
        for(int i:keys.indices((String)joints.getSelectedItem())){
            keyList.addItem(i+1);
            markers.put(i,label("◆",10,true,TEAL));
        }
        slider.setPaintLabels(false);
        slider.setLabelTable(markers.isEmpty()?null:markers);
        slider.setPaintLabels(!markers.isEmpty());
        keyList.setSelectedIndex(-1);
        changing=false;
    }

    private void showFrame() {
        if(action==null || joints.getSelectedIndex()<0)return;
        int f=slider.getValue();
        String joint=(String)joints.getSelectedItem();
        float[] v=keys.offset(joint,f);
        for(int i=0;i<6;i++)values[i].setValue((double)v[i]);
        changing=true;
        keyList.setSelectedItem(keys.indices(joint).contains(f)?Integer.valueOf(f+1):null);
        changing=false;
        coordinates.setText((bank.rig.flags[joints.getSelectedIndex()]&8)!=0?"Model-space translation":"Local translation");
        clock.setText((f+1)+"  /  "+action.frames);
        view.showPose(bank.rig,action,f,joint);
    }

    private void stop(){timer.stop();play.setText("Play");}
    private void toggle(){
        if(timer.isRunning()){stop();return;}
        started=System.nanoTime()-(long)(slider.getValue()*1e9/action.fps);
        timer.start();
        play.setText("Pause");
    }
    private void tick(){
        if(timer.isRunning())slider.setValue((int)(((System.nanoTime()-started)*action.fps/1e9)%action.frames));
    }

    private void openTrainer() throws Exception {
        stop();
        JTextField location=new JTextField(folder==null?prefs.get("motion.romfs",""):folder.toString(),29);
        JPanel line=row();
        line.add(location);
        line.add(btn("Browse…",()->{
            Path p=directory("Open the extracted RomFS folder",folder);
            if(p!=null)location.setText(p.toString());
        }));
        JComboBox<Kind> kind=new JComboBox<>(Kind.values());
        if(bank!=null)kind.setSelectedItem(bank.kind);
        JSpinner entry=number(bank==null?Kind.FIELD.example:bank.entry,0,65535);
        kind.addActionListener(e -> entry.setValue(((Kind)kind.getSelectedItem()).example));
        JPanel options=row();
        options.add(kind);
        options.add(new JLabel("   Trainer entry"));
        options.add(entry);
        if(!ok("Open trainer",new Object[]{"ORAS RomFS folder containing the a directory",line,options,
            "Male player defaults     Overworld 172     •     Battle 27"}))return;
        entry.commitEdit();
        if(location.getText().trim().isEmpty())throw new IOException("Choose a RomFS folder with Browse.");
        Path base=Paths.get(location.getText().trim()).toAbsolutePath().normalize();
        Kind type=(Kind)kind.getSelectedItem();
        int id=(Integer)entry.getValue();
        if(!Files.isRegularFile(base.resolve(type.path)))throw new IOException("This folder does not contain "+type.path+". Choose the extracted RomFS folder.");
        if(!discard())return;
        AnimationBank loaded=waitFor("Reading trainer actions…",()->new AnimationBank(base,type,id));
        setBank(loaded);
        folder=base;
        prefs.put("motion.romfs",folder.toString());
    }

    private final class Slot {
        final int id;
        final String name;
        Slot(AnimationBank b,int id) {
            this.id=id;
            name=names.getOrDefault(b.kind.name()+"."+b.entry+"."+id,"Action "+id);
        }
        @Override public String toString(){return String.format(Locale.ROOT,"  %03d    %s",id,name);}
    }
    private void readLabels(){
        InputStream file=getClass().getResourceAsStream("/ctrmap/resources/trainer-slots.tsv");
        if(file==null)return;
        try(BufferedReader r=new BufferedReader(new InputStreamReader(file,StandardCharsets.UTF_8))) {
            for(String line;(line=r.readLine())!=null;){
                String[] parts=line.split("\t");
                if(parts.length==4)names.put(parts[0]+"."+parts[1]+"."+parts[2],parts[3]);
            }
        }catch(IOException ex){status.setText("Showing numeric slot names. "+ex.getMessage());}
    }

    void setBank(AnimationBank next) {
        List<Slot> list=new ArrayList<>();
        for(int i=1;i<next.pack.count;i++)if(next.pack.used(i))list.add(new Slot(next,i));
        if(list.isEmpty())throw new IllegalArgumentException("No trainer actions in this bank.");
        next.read(list.get(0).id);
        stop();
        changing=true;
        bank=next;
        slots.clear();
        for(Slot s:list)slots.addElement(s);
        count.setText("ACTIONS     "+slots.size());
        joints.setModel(new DefaultComboBoxModel<>(bank.rig.names));
        if(Arrays.asList(bank.rig.names).contains("Waist"))joints.setSelectedItem("Waist");
        source.setText("ORAS    /    "+bank.kind+"    /    "+bank.entry);
        source.setToolTipText(bank.source.toString());
        changing=false;
        loadSlot(list.get(0).id);
        for(JComponent c:needsClip)c.setEnabled(true);
    }

    private void selectRow(int id){
        changing=true;
        for(int i=0;i<slots.size();i++)if(slots.get(i).id==id){
            actions.setSelectedIndex(i);
            actions.ensureIndexIsVisible(i);
            break;
        }
        changing=false;
    }
    void loadSlot(int id){
        MotionData clip=bank.read(id);
        selected=id;
        selectRow(id);
        setAction(new MotionData(actions.getSelectedValue().name,clip.fps,clip.tracks),false);
    }
    void setAction(MotionData data,boolean edited){
        bank.validate(data);
        stop();
        dirty=edited;
        undo.clear();
        redo.clear();
        keys=new PoseKeys(data);
        action=data;
        changing=true;
        slider.setMaximum(data.frames-1);
        slider.setValue(0);
        changing=false;
        title.setText(data.name);
        title.setToolTipText(data.name);
        stats.setText(String.format(Locale.ROOT,"Slot %03d     •     %d joints     •     %d samples     •     %.2f s at %.0f fps",
            selected,bank.rig.names.length,data.frames,(data.frames-1)/data.fps,data.fps));
        status.setText("Pick a joint, scrub to a frame, enter offsets and choose Set key. Press Play to review.");
        refreshKeys();
        showFrame();
    }

    private void duration(boolean fresh) throws Exception {
        stop();
        int t=slider.getValue();
        JTextField name=new JTextField(fresh?"New action":action.name,30);
        JSpinner samples=number(fresh?31:action.frames,2,MotionData.MAX_FRAMES);
        JPanel line=row();
        line.add(samples);
        line.add(btn("Match slot ("+bank.pack.samples(selected)+")",()->samples.setValue(bank.pack.samples(selected))));
        if(!ok(fresh?"New action from pose":"Retime action",new Object[]{"Action name",name,
            "Samples at 30 fps, including the end pose",line,
            fresh?"Frame "+(t+1)+" will become the starting pose throughout the new action.":"This bakes current keys and resamples the whole action."}))return;
        samples.commitEdit();
        int n=(Integer)samples.getValue();
        String label=name.getText().trim();
        if(fresh) {
            if(!discard())return;
            Map<String,float[][]> tracks=new LinkedHashMap<>();
            for(String j:bank.rig.names) {
                float[][] track=new float[n][];
                for(int f=0;f<n;f++)track[f]=action.tracks.get(j)[t].clone();
                tracks.put(j,track);
            }
            setAction(new MotionData(label,30,tracks),true);
        }else setAction(new MotionData(label,30,action.retime(n,30).tracks),true);
    }

    private Path chooseBlender() {
        String known=prefs.get("motion.blender","");
        if(!known.isEmpty() && Files.isExecutable(Paths.get(known)))return Paths.get(known);
        JFileChooser ch=new JFileChooser();
        ch.setDialogTitle("Locate Blender 4.3 or later (blender.exe)");
        String pf=System.getenv("ProgramFiles");
        if(pf!=null)ch.setCurrentDirectory(new File(pf,"Blender Foundation"));
        if(ch.showOpenDialog(this)!=JFileChooser.APPROVE_OPTION)return null;
        return ch.getSelectedFile().toPath();
    }

    private void importAction() throws Exception {
        stop();
        JFileChooser ch=new JFileChooser();
        ch.setDialogTitle("Import a Blender project or Porymap3D action");
        ch.setFileFilter(new FileNameExtensionFilter("Trainer actions (*.blend, *.p3a)","blend","p3a"));
        if(lastAction!=null)ch.setCurrentDirectory(lastAction.toFile());
        if(ch.showOpenDialog(this)!=JFileChooser.APPROVE_OPTION)return;
        Path file=ch.getSelectedFile().toPath();
        lastAction=file.getParent();
        MotionData loaded;
        String name=file.getFileName().toString().toLowerCase(Locale.ROOT);
        if(name.endsWith(".blend")) {
            Path blender=chooseBlender();
            if(blender==null)return;
            List<BlenderBridge.Action> list;
            try { list=waitFor("Reading Blender actions…",()->BlenderBridge.list(blender,file)); }
            catch(Exception ex){prefs.remove("motion.blender");throw ex;}
            prefs.put("motion.blender",blender.toString());
            JList<BlenderBridge.Action> choice=new JList<>(list.toArray(new BlenderBridge.Action[0]));
            choice.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            choice.setSelectedIndex(0);
            choice.setFixedCellHeight(27);
            JScrollPane scroll=new JScrollPane(choice);
            scroll.setPreferredSize(new Dimension(560,330));
            if(!ok("Choose Blender action",new Object[]{list.size()+" actions in "+file.getFileName(),scroll}))return;
            BlenderBridge.Action item=choice.getSelectedValue();
            int foot=Arrays.asList(bank.rig.names).indexOf("LFoot");
            boolean worldFeet=foot>=0 && (bank.rig.flags[foot]&8)!=0;
            loaded=waitFor("Baking the selected action…",()->BlenderBridge.bake(blender,file,item,worldFeet));
        }else if(name.endsWith(".p3a"))loaded=waitFor("Reading action…",()->MotionData.read(file));
        else throw new IOException("Choose a .blend or .p3a file.");
        bank.validate(loaded);
        if(discard())setAction(loaded,true);
    }

    private void saveAction() throws Exception {
        stop();
        JFileChooser ch=new JFileChooser();
        ch.setDialogTitle("Save baked Porymap3D action");
        if(lastAction!=null)ch.setCurrentDirectory(lastAction.toFile());
        ch.setSelectedFile(new File(action.name.replaceAll("[^a-zA-Z0-9_-]+","-")+".p3a"));
        ch.setFileFilter(new FileNameExtensionFilter("Porymap3D action (*.p3a)","p3a"));
        if(ch.showSaveDialog(this)!=JFileChooser.APPROVE_OPTION)return;
        File f=ch.getSelectedFile();
        Path dest=(f.getName().toLowerCase(Locale.ROOT).endsWith(".p3a")?f:new File(f+".p3a")).toPath();
        if(Files.exists(dest)&&!ok("Replace saved action?","Replace "+dest+"?"))return;
        waitFor("Writing action…",()->{action.write(dest);return null;});
        lastAction=dest.getParent();
        dirty=false;
        status.setText("Saved all joint samples to "+dest);
    }

    private void build() throws Exception {
        stop();
        JSpinner target=number(selected,1,bank.pack.count-1);
        JLabel info=new JLabel();
        Runnable describe=()->{
            int n=(Integer)target.getValue();
            info.setText(bank.pack.used(n)?"Replaces "+new Slot(bank,n).name+" in the mod. Original length is "+bank.pack.samples(n)+" samples.":
                "Unused slot. An event must request this ID before the game will play it.");
        };
        target.addChangeListener(e -> describe.run());
        describe.run();
        if(!ok("Build a LayeredFS mod",new Object[]{bank.kind+"   /   Entry "+bank.entry+"   /   "+action.frames+" samples",
            "Destination slot",target,info,"Only skeletal motion changes. Game speed, effects and event timing stay the same.",
            "The next step writes a new romfs folder under your chosen mod folder."}))return;
        target.commitEdit();
        int n=(Integer)target.getValue();
        Path out=directory("Choose a separate mod folder",null);
        if(out==null)return;
        AnimationBank.Result built=waitFor("Packing and checking the new archive…",()->bank.build(out,selected,n,action));
        status.setText("Verified slot "+n+"   •   "+built.decoded.frames+" samples   •   "+built.path);
        JOptionPane.showMessageDialog(this,"Verified "+bank.kind+" entry "+bank.entry+", slot "+n+" after reopening the mod.\n"+
            built.decoded.frames+" samples  •  "+built.bytes+" motion bytes\n\n"+built.path+
            "\n\nUse the mod folder with LayeredFS. Save the editable action separately.","Build complete",JOptionPane.INFORMATION_MESSAGE);
    }

    private <T> T waitFor(String message,Callable<T> job) throws Exception {
        JDialog box=new JDialog(this,"Animation Studio",true);
        box.setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        JPanel content=panel(new BorderLayout(0,12),PAPER,22);
        content.add(label(message,14,true,INK),BorderLayout.NORTH);
        JProgressBar bar=new JProgressBar();
        bar.setPreferredSize(new Dimension(300,9));
        bar.setIndeterminate(true);
        content.add(bar,BorderLayout.SOUTH);
        box.add(content);
        box.pack();
        box.setLocationRelativeTo(this);
        SwingWorker<T,Void> worker=new SwingWorker<T,Void>() {
            @Override protected T doInBackground()throws Exception{return job.call();}
            @Override protected void done(){box.dispose();}
        };
        worker.execute();
        box.setVisible(true);
        try{return worker.get();}
        catch(java.util.concurrent.ExecutionException ex){
            if(ex.getCause() instanceof Exception)throw (Exception)ex.getCause();
            throw ex;
        }
    }

    private Path directory(String what,Path initial) {
        JFileChooser ch=new JFileChooser();
        ch.setDialogTitle(what);
        ch.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if(initial!=null)ch.setCurrentDirectory(initial.toFile());
        return ch.showOpenDialog(this)==JFileChooser.APPROVE_OPTION?ch.getSelectedFile().toPath():null;
    }
    private boolean ok(String title,Object msg){
        return JOptionPane.showConfirmDialog(this,msg,title,JOptionPane.OK_CANCEL_OPTION,
            JOptionPane.PLAIN_MESSAGE)==JOptionPane.OK_OPTION;
    }
    private boolean discard(){
        return !dirty || ok("Discard action changes?","The current action has unsaved changes. Discard them?");
    }
    private void error(Exception ex){
        JOptionPane.showMessageDialog(this,ex.getMessage()==null?ex.toString():ex.getMessage(),"Animation Studio",JOptionPane.ERROR_MESSAGE);
    }
    private interface Task {void run() throws Exception;}
    private JButton btn(String label,Task run){
        JButton b=new JButton(label);
        b.addActionListener(e -> {try{run.run();}catch(Exception ex){error(ex);}});
        return b;
    }
    private JButton tool(String text,Task task){JButton b=btn(text,task);needsClip.add(b);return b;}
    private static JPanel row(){JPanel r=new JPanel(new FlowLayout(FlowLayout.LEFT,5,0));r.setOpaque(false);return r;}
    private static JPanel panel(LayoutManager layout,Color color,int pad){
        JPanel p=new JPanel(layout);
        p.setBackground(color);
        p.setBorder(new EmptyBorder(pad,pad,pad,pad));
        return p;
    }
    private static void put(JPanel p,JComponent c,int h) {
        c.setAlignmentX(Component.LEFT_ALIGNMENT);
        c.setPreferredSize(new Dimension(175,h));
        c.setMaximumSize(new Dimension(Integer.MAX_VALUE,h));
        p.add(c);
        p.add(Box.createVerticalStrut(5));
    }
    private static JSpinner number(int n,int min,int max){return new JSpinner(new SpinnerNumberModel(n,min,max,1));}
}
