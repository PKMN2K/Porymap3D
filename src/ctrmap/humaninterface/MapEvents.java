package ctrmap.humaninterface;

import ctrmap.LoadedZone;
import ctrmap.Ui;
import ctrmap.Workspace;
import ctrmap.ZoneLinker;
import ctrmap.formats.scripts.TalkerScriptWizard;
import ctrmap.formats.scripts.ZoneScriptAnalyzer;
import ctrmap.formats.text.LocationNames;
import ctrmap.formats.zone.ZoneEntities;
import ctrmap.formats.zone.ZoneEntities.NPC;
import ctrmap.formats.zone.ZoneEntities.Warp;
import ctrmap.humaninterface.MapEventOps.Entry;
import ctrmap.humaninterface.MapEventOps.Kind;

import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import static ctrmap.humaninterface.EditorDesk.*;

/** Modal view of the current zone's native event lists and their positions on the tile map. */
public final class MapEvents extends JPanel {
    private final LoadedZone owner;
    private final int zone;
    private final TileMapPanel map;
    private final ZoneEditors views;
    private final UndoHistory history;
    private final NPCEditForm npcForm;
    private final ScriptEditor scripts;
    private final IntConsumer rawScript;
    private final Runnable showWorld;
    private final List<Entry> rows=new ArrayList<>();
    private final JTextField search=new JTextField();
    private final JComboBox<String> kinds=new JComboBox<>();
    private final JLabel status=label("",12,true,TEAL), coords=label("",12,true,INK);
    private final Preview preview=new Preview();
    private final JTable table=new JTable(new EventTable());
    private final JButton edit=action("Edit…",()->fields(false,false));
    private final JButton duplicate=action("Duplicate…",()->fields(false,true));
    private final JButton move=action("Move here",this::move);
    private final JButton remove=action("Delete…",this::removeEvent);
    private final JButton commands=action("Commands…",this::commands);
    private final JButton dialogue=action("Dialogue…",this::dialogue);
    private final JButton raw=action("Script source",this::source);
    private final JButton undo=action("Undo",()->travel(true)), redo=action("Redo",()->travel(false));
    private Point cursor;
    private Runnable afterClose;

    public static void open(JFrame frame,LoadedZone loadedZone,TileMapPanel map,ZoneEditors views,
                            UndoHistory history,NPCEditForm npcForm,ScriptEditor scripts,
                            IntConsumer rawScript,Runnable showWorld){
        if(!loadedZone.isOpen() || loadedZone.index()<0 || loadedZone.open().entities==null
                || !map.loaded || map.width<=0 || map.height<=0){
            Ui.message(frame,"Open a game map with tiles and event data first.","Map events",JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        if(!views.commit())return;
        history.settle();
        MapEvents panel=new MapEvents(loadedZone,map,views,history,npcForm,scripts,rawScript,showWorld);
        Ui.formOption(frame,panel,"Map events",JOptionPane.DEFAULT_OPTION,JOptionPane.PLAIN_MESSAGE,new Object[]{"Done"},null);
        if(panel.afterClose!=null)panel.afterClose.run();
    }

    private MapEvents(LoadedZone owner,TileMapPanel map,ZoneEditors views,UndoHistory history,
                      NPCEditForm npcForm,ScriptEditor scripts,IntConsumer rawScript,Runnable showWorld) {
        super(new BorderLayout());
        this.owner=owner;zone=owner.index();this.map=map;this.views=views;this.history=history;
        this.npcForm=npcForm;this.scripts=scripts;this.rawScript=rawScript;this.showWorld=showWorld;
        cursor=availableTile(new Point(map.width/2,map.height/2));
        JPanel header=new JPanel(new BorderLayout(20,0)); header.setBackground(INK);
        header.setBorder(new EmptyBorder(12,16,12,16));
        header.add(label("Map events",18,true,Color.WHITE),BorderLayout.WEST);
        header.add(label(LocationNames.zoneLabel(Workspace.session(),owner.open().header.parentMap,zone),
                14,true,new Color(0x9ae6da)),BorderLayout.CENTER);
        add(header,BorderLayout.NORTH);

        JPanel sidebar=new JPanel(new BorderLayout(0,8));
        JPanel filters=new JPanel(new BorderLayout(6,0));
        kinds.addItem("All events");
        for(Kind k:Kind.values())kinds.addItem(k.label);
        filters.add(kinds,BorderLayout.WEST);
        search.putClientProperty("JTextField.placeholderText","Search events, scripts or tiles");
        search.putClientProperty("JTextField.showClearButton",true);
        filters.add(search,BorderLayout.CENTER);
        sidebar.add(filters,BorderLayout.NORTH);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setRowHeight(29);table.setShowGrid(false);
        table.setFillsViewportHeight(true);
        table.setSelectionBackground(new Color(0xd5f2ee)); table.setSelectionForeground(INK);
        int[] widths={100,40,78,175};
        for(int i=0;i<widths.length;i++)table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        ctrmap.util.Selections.onSettled(table,()->{
            if(selected()!=null){cursor=selected().tile();preview.reveal();}
            updateControls();
        });
        table.addMouseListener(new MouseAdapter(){
            @Override public void mouseClicked(MouseEvent e){
                if(e.getClickCount()==2 && table.rowAtPoint(e.getPoint())>=0)edit.doClick();
            }
        });
        sidebar.add(new JScrollPane(table),BorderLayout.CENTER);
        JPanel tools=new JPanel(new GridLayout(3,3,5,5));
        JButton create=action("New…",()->fields(true,false));
        JButton wizard=action("Template…",this::template);
        wizard.setToolTipText("Add a talker, sign, gift or battle at this tile. The wizard saves the map to the workspace.");
        duplicate.setToolTipText("Start from a copy at the selected tile. Use Commands for an independent script.");
        commands.setToolTipText("Build a new event script and bind it to the selected event.");
        dialogue.setToolTipText("Edit a simple talker's dialogue using the NPC editor.");
        move.setToolTipText("Select an event, click a destination on the map, then move it here.");
        for(JButton b:new JButton[]{create,wizard,edit,duplicate,move,remove,commands,dialogue,raw})tools.add(b);
        sidebar.add(tools,BorderLayout.SOUTH);

        JPanel canvas=new JPanel(new BorderLayout(0,8));
        canvas.setBorder(new EmptyBorder(0,6,0,0));
        JPanel top=new JPanel(new BorderLayout());
        top.add(coords,BorderLayout.CENTER);
        JPanel zoom=new JPanel(new FlowLayout(FlowLayout.RIGHT,4,0));
        zoom.add(action("−",()->preview.zoom(preview.scale-2)));
        zoom.add(action("+",()->preview.zoom(preview.scale+2)));
        zoom.add(action("Fit",preview::fit));
        zoom.add(action("Show on map",this::jump));
        top.add(zoom,BorderLayout.EAST);
        canvas.add(top,BorderLayout.NORTH);
        JScrollPane viewport=new JScrollPane(preview);
        viewport.getVerticalScrollBar().setUnitIncrement(32);
        viewport.getHorizontalScrollBar().setUnitIncrement(32);
        canvas.add(viewport,BorderLayout.CENTER);
        JPanel legend=new JPanel(new FlowLayout(FlowLayout.LEFT,9,0));
        for(Kind k:Kind.values())legend.add(label("● "+k.label,12,true,color(k)));
        canvas.add(legend,BorderLayout.SOUTH);
        JSplitPane split=new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,sidebar,canvas);
        split.setBorder(new EmptyBorder(12,12,6,12));
        split.setDividerLocation(430);
        sidebar.setMinimumSize(new Dimension(355,300));canvas.setMinimumSize(new Dimension(365,300));
        add(split,BorderLayout.CENTER);
        JPanel footer=new JPanel(new BorderLayout(15,0));
        footer.setBorder(new EmptyBorder(6,15,11,12));
        footer.add(status,BorderLayout.WEST);
        footer.add(label("Click a marker to select it, or an empty tile to place an event.",12,false,MUTED),BorderLayout.CENTER);
        JPanel controls=new JPanel(new FlowLayout(FlowLayout.RIGHT,5,0));
        controls.add(undo);controls.add(redo);
        footer.add(controls,BorderLayout.EAST);add(footer,BorderLayout.SOUTH);
        kinds.addActionListener(e->filter(selected()));
        search.getDocument().addDocumentListener(new DocumentListener(){
            public void changedUpdate(DocumentEvent e){filter(selected());}
            public void insertUpdate(DocumentEvent e){filter(selected());}
            public void removeUpdate(DocumentEvent e){filter(selected());}
        });
        registerKeyboardAction(e->undo.doClick(),KeyStroke.getKeyStroke("control Z"),JComponent.WHEN_IN_FOCUSED_WINDOW);
        registerKeyboardAction(e->redo.doClick(),KeyStroke.getKeyStroke("control Y"),JComponent.WHEN_IN_FOCUSED_WINDOW);
        Rectangle screen=GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        setPreferredSize(new Dimension(Math.min(1180,screen.width-64),Math.min(700,screen.height-124)));
        filter(null);
    }
    @Override public void addNotify(){
        super.addNotify();
        SwingUtilities.invokeLater(()->{if(isShowing())preview.fit();});
    }

    private void close(){
        JOptionPane pane=(JOptionPane)SwingUtilities.getAncestorOfClass(JOptionPane.class,this);
        if(pane!=null)pane.setValue(JOptionPane.CLOSED_OPTION);
    }

    /** Avoid defaulting to an arrival door or another event, even when the list is filtered. */
    private Point availableTile(Point from){
        java.util.Set<Point> used=new java.util.HashSet<>();
        for(Entry e:MapEventOps.entries(data()))used.add(e.tile());
        if(!used.contains(from) && map.getRegionForTile(from.x,from.y)!=null)return new Point(from);
        Point nearest=null;
        double distance=Double.MAX_VALUE;
        for(int y=0;y<map.height;y+=40)for(int x=0;x<map.width;x+=40){
            if(map.getRegionForTile(x,y)==null)continue;
            int anchorX=Math.max(x,Math.min(x+39,from.x)),anchorY=Math.max(y,Math.min(y+39,from.y));
            if(from.distanceSq(anchorX,anchorY)>=distance)continue;
            for(int dy=0;dy<40 && y+dy<map.height;dy++)for(int dx=0;dx<40 && x+dx<map.width;dx++){
                double d=from.distanceSq(x+dx,y+dy);
                if(d>=distance)continue;
                Point tile=new Point(x+dx,y+dy);
                if(!used.contains(tile)){distance=d;nearest=tile;}
            }
        }
        return nearest==null?new Point(from):nearest;
    }

    private JButton action(String text,Runnable f){
        JButton b=new JButton(text);
        b.addActionListener(e->{
            try{
                if(!owner.isOpen() || owner.index()!=zone){close();return;}
                f.run();
            }catch(RuntimeException problem){
                Ui.message(this,Ui.reason(problem),"Map events",JOptionPane.WARNING_MESSAGE);
            }
        });
        return b;
    }
    private ZoneEntities data(){return owner.open().entities;}
    private Entry selected(){
        int i=table.getSelectedRow();return i<0 || i>=rows.size()?null:rows.get(i);
    }
    private String detail(Entry e){
        if(e.record instanceof Warp){
            Warp w=(Warp)e.record;
            return w.isUnset()?"No destination":"Map "+w.targetZone+"  →  Warp "+w.targetWarpId;
        }
        String id=e.script()==0?"No script":(e.script()>=TalkerScriptWizard.ENGINE_RESERVED_MIN?"Engine ":"Script ")+e.script();
        return e.kind==Kind.NPC ? "Model "+((NPC)e.record).model+"  ·  "+id : id;
    }
    private String tileText(Point p){return p.x+", "+p.y;}
    private final class EventTable extends AbstractTableModel {
        private final String[] names={"Type","ID","Tile","Action"};
        public int getRowCount(){return rows.size();}
        public int getColumnCount(){return names.length;}
        public String getColumnName(int i){return names[i];}
        public Object getValueAt(int row,int col){
            Entry e=rows.get(row);
            switch(col){
                case 0:return e.kind.label;
                case 1:return e.index;
                case 2:return tileText(e.tile());
                default:return detail(e);
            }
        }
    }
    private void filter(Entry target){
        String term=search.getText().trim().toLowerCase(Locale.ROOT);
        int type=kinds.getSelectedIndex()-1, selection=-1;
        rows.clear();
        List<Entry> all=MapEventOps.entries(data());
        for(Entry e:all){
            if(type>=0 && e.kind.ordinal()!=type)continue;
            if(!(e.kind+" "+e.index+" "+tileText(e.tile())+" "+detail(e)).toLowerCase(Locale.ROOT).contains(term))continue;
            if(target!=null && e.kind==target.kind && e.index==target.index)selection=rows.size();
            rows.add(e);
        }
        ((EventTable)table.getModel()).fireTableDataChanged();
        if(selection>=0)select(selection);
        status.setText(rows.size()+" of "+all.size()+" events");
        updateControls();
    }
    private void select(int index){
        table.setRowSelectionInterval(index,index);
        table.scrollRectToVisible(table.getCellRect(index,0,true));
        cursor=rows.get(index).tile();updateControls();
    }
    private void updateControls(){
        Entry e=selected();
        coords.setText("Tile   "+tileText(cursor));
        String none=e==null?"Select an event first.":null;
        Ui.offer(edit,none);Ui.offer(duplicate,none);Ui.offer(remove,none);
        Ui.offer(move,e==null?none:cursor.equals(e.tile())?"Click a new tile on the map.":null);
        Ui.offer(commands,owner.open().game()!=ctrmap.gamedef.GameType.ORAS?"Commands require Omega Ruby or Alpha Sapphire.":
                e==null?none:e.kind==Kind.WARP?"Use Edit to set a warp destination.":null);
        Ui.offer(raw,e!=null && e.script()>0 && e.script()<TalkerScriptWizard.ENGINE_RESERVED_MIN
                ?null:"Select an event with an assigned local script.");
        Ui.offer(dialogue,e!=null && e.kind==Kind.NPC && raw.isEnabled() && owner.open().s!=null
                && ZoneScriptAnalyzer.findTalkerPattern(owner.open().s,e.script())!=null
                ?null:"Select a simple talking NPC. Use Commands for longer conversations.");
        Ui.offer(undo,history.canUndo()?null:"Nothing to undo on this map.");
        Ui.offer(redo,history.canRedo()?null:"Nothing to redo on this map.");
        if(undo.isEnabled())undo.setToolTipText(history.undoName());
        if(redo.isEnabled())redo.setToolTipText(history.redoName());
        preview.repaint();
    }
    private void changed(Entry focus){
        views.showEntities(owner.open());
        map.repaint();
        history.settle();
        if(focus!=null){search.setText("");kinds.setSelectedIndex(0);}
        filter(focus);
    }
    private void travel(boolean back){
        Entry e=selected();
        history.act(this,back);changed(e);
    }
    private void fields(boolean create,boolean copy){
        Entry e=selected();
        Kind kind;
        if(create){
            int choice=Math.max(0,kinds.getSelectedIndex()-1);
            kind=(Kind)Ui.input(this,"Choose an event type for tile "+tileText(cursor)+".","New event",
                    JOptionPane.PLAIN_MESSAGE,Kind.values(),Kind.values()[choice]);
            if(kind==null)return;
        }else kind=e.kind;
        Object draft=create?kind.create():e.draft();
        Point at=copy && e.tile().equals(cursor)?availableTile(cursor):cursor;
        MapEventFields form=new MapEventFields(this,owner,map,npcForm,draft,create||copy,at);
        if(!form.edit((create?"New ":copy?"Duplicate ":"Edit ")+kind.label))return;
        if(!create)e.requireCurrent(data());
        history.settle();
        int i=MapEventOps.apply(data(),kind,create||copy?-1:e.index,draft);
        changed(new Entry(kind,i,draft));
    }
    private void move(){
        Entry e=selected();e.requireCurrent(data());
        checkTile(map,cursor,MapEventOps.width(e.record),MapEventOps.height(e.record));
        Object draft=e.draft();
        MapEventOps.place(draft,cursor,ground(map));
        history.settle();
        MapEventOps.apply(data(),e.kind,e.index,draft);
        changed(e);
    }
    static ZoneEntities.GroundHeight ground(TileMapPanel map){
        return map.colls==null?ZoneEntities.GroundHeight.NONE:map::getHeightAtWorldLoc;
    }
    static void checkTile(TileMapPanel map,Point tile,int w,int h){
        if(w<1 || h<1 || tile.x<0 || tile.y<0 || tile.x>map.width-w || tile.y>map.height-h)
            throw new IllegalArgumentException("Select a tile and size that fit on the map.");
        for(int x=tile.x/40;x<=(tile.x+w-1)/40;x++)
            for(int y=tile.y/40;y<=(tile.y+h-1)/40;y++)
                if(map.getRegionForTile(x*40,y*40)==null)
                    throw new IllegalArgumentException("This selection includes a missing region. Choose a tile on the map.");
    }
    private void removeEvent(){
        Entry e=selected();e.requireCurrent(data());
        if(e.kind==Kind.WARP){
            List<String> refs=ZoneLinker.inboundAt(zone,e.index,owner.count(),ZoneLinker.warpsNow(Workspace.session(),zone,data()));
            if(!refs.isEmpty())throw new IllegalStateException("Deleting this warp could break an arrival. Check the links first.\n"+refs.get(0));
        }
        if(Ui.confirm(this,"Delete "+e.kind+" "+e.index+" at "+tileText(e.tile())+"?\n"
                +"Later IDs of this type will shift. Review any scripts that use those IDs.\n"
                +"Scripts and dialogue will remain in the game.","Delete event",JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.WARNING_MESSAGE)!=JOptionPane.OK_OPTION)return;
        history.settle();MapEventOps.remove(data(),e);changed(null);
    }
    private void commands(){
        Entry e=selected();e.requireCurrent(data());
        if(EventScripts.edit(this,owner,scripts,history,e.record))changed(e);
    }
    private void dialogue(){
        Entry e=selected();e.requireCurrent(data());
        history.settle();npcForm.editEventDialogue(e.index);changed(e);
    }
    private void template(){
        checkTile(map,cursor,1,1);
        int npcs=data().npcs.size(),objects=data().furniture.size();
        history.settle();npcForm.createEventAt(cursor);
        Entry focus=null;
        if(data().npcs.size()>npcs)focus=new Entry(Kind.NPC,npcs,data().npcs.get(npcs));
        else if(data().furniture.size()>objects)focus=new Entry(Kind.OBJECT,objects,data().furniture.get(objects));
        changed(focus);
    }
    private void source(){
        int id=selected().script();afterClose=()->rawScript.accept(id);close();
    }
    private void jump(){
        afterClose=this::revealOnMap;close();
    }
    private void revealOnMap(){
        showWorld.run();
        SwingUtilities.invokeLater(()->{
            Point origin=map.imageOrigin();
            Rectangle r=map.getVisibleRect();
            r.x=origin.x+(int)Math.round((cursor.x+.5)*10*map.tilemapScale)-r.width/2;
            r.y=origin.y+(int)Math.round((cursor.y+.5)*10*map.tilemapScale)-r.height/2;
            map.scrollRectToVisible(r);
        });
    }

    private Color color(Kind k){
        switch(k){
            case NPC:return new Color(0x087d79);
            case WARP:return new Color(0x3863ad);
            case STEP:return new Color(0xb15119);
            case AREA:return new Color(0x9e3e64);
            default:return new Color(0x734ea0);
        }
    }
    private final class Preview extends JPanel {
        int scale=12;
        Preview(){
            setBackground(INK);
            setCursor(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR));
            addMouseListener(new MouseAdapter(){
                @Override public void mousePressed(MouseEvent e){
                    int x=Math.floorDiv(e.getX()-left(),scale),y=Math.floorDiv(e.getY()-top(),scale);
                    if(x<0 || y<0 || x>=map.width || y>=map.height)return;
                    Point tile=new Point(x,y);
                    if(!e.isShiftDown())for(int n=1;n<=rows.size();n++){
                        int i=(table.getSelectedRow()+n)%rows.size();
                        Entry row=rows.get(i);
                        if(row.tile().equals(tile)){select(i);return;}
                    }
                    cursor=tile;updateControls();
                }
            });
            setToolTipText("Click a marker to select it. Shift-click to place on an occupied tile.");
        }
        int left(){return Math.max(0,(getWidth()-map.width*scale)/2);}
        int top(){return Math.max(0,(getHeight()-map.height*scale)/2);}
        @Override public Dimension getPreferredSize(){
            return map==null?new Dimension(400,400):new Dimension(map.width*scale,map.height*scale);
        }
        void fit(){
            Dimension d=getParent().getSize();
            zoom(Math.min(d.width/map.width,d.height/map.height));
        }
        void zoom(int next){
            scale=Math.max(1,Math.min(48,next));revalidate();repaint();SwingUtilities.invokeLater(this::reveal);
        }
        void reveal(){
            scrollRectToVisible(new Rectangle(left()+cursor.x*scale-25,top()+cursor.y*scale-25,scale+50,scale+50));
        }
        @Override protected void paintComponent(Graphics graphics){
            super.paintComponent(graphics);
            Graphics2D g=(Graphics2D)graphics.create();
            int width=map.width*scale,height=map.height*scale;
            g.translate(left(),top());
            g.drawImage(map.tilemapScaledImage,0,0,width,height,null);
            if(scale>=10){
                g.setColor(new Color(23,45,72,55));
                for(int x=0;x<=width;x+=scale)g.drawLine(x,0,x,height);
                for(int y=0;y<=height;y+=scale)g.drawLine(0,y,width,y);
            }
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            for(Entry e:rows)if(e!=selected())marker(g,e,false);
            if(selected()!=null)marker(g,selected(),true);
            int x=cursor.x*scale,y=cursor.y*scale;
            g.setStroke(new BasicStroke(3));g.setColor(INK);g.drawRect(x,y,scale,scale);
            g.setStroke(new BasicStroke(1));g.setColor(Color.YELLOW);g.drawRect(x,y,scale,scale);
            g.dispose();
        }
        private void marker(Graphics2D g,Entry e,boolean active){
            Point p=e.tile();
            int x=p.x*scale,y=p.y*scale;
            int w=Math.max(1,MapEventOps.width(e.record))*scale,h=Math.max(1,MapEventOps.height(e.record))*scale;
            Color c=color(e.kind);
            g.setColor(new Color(c.getRed(),c.getGreen(),c.getBlue(),active?125:62));
            g.fillRect(x,y,w,h);
            g.setColor(c);g.drawRect(x,y,w,h);
            int size=Math.max(6,scale-2)+(active?4:0);
            x+=(scale-size)/2;y+=(scale-size)/2;
            g.fillOval(x,y,size,size);
            g.setColor(Color.WHITE);g.drawOval(x,y,size,size);
        }
    }
}
