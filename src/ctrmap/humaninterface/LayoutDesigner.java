package ctrmap.humaninterface;

import ctrmap.MapLayout;
import ctrmap.formats.h3d.BuildingCatalog;
import ctrmap.formats.tilemap.TilePalette;
import java.awt.*;
import java.awt.event.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.filechooser.FileNameExtensionFilter;
import static ctrmap.humaninterface.EditorDesk.*;
import static ctrmap.humaninterface.LayoutCanvas.Layer;
import static ctrmap.humaninterface.LayoutCanvas.Tool;

/** Paint, save and review a reusable layout before choosing to replace a live region. */
public final class LayoutDesigner extends JDialog {
    private final LayoutCanvas canvas;
    private final LayoutPreview preview = new LayoutPreview();
    private final JLabel name = label("",15,true,Color.WHITE);
    private final JLabel status = label("Right-click to sample a tile.",12,false,MUTED);
    private final JLabel stats = label("",12,false,MUTED);
    private final JTabbedPane palette = new JTabbedPane();
    private final JList<TilePalette> tiles = new JList<>(TilePalette.brushes());
    private final DefaultListModel<BuildingCatalog.Entry> catalog = new DefaultListModel<>();
    private final JList<BuildingCatalog.Entry> objects = new JList<>(catalog);
    private final JTextField search = new JTextField();
    private final JCheckBox erase = new JCheckBox("Remove objects");
    private final JCheckBox markers = new JCheckBox("NPCs & warps",true);
    private final JToggleButton[] levels = new JToggleButton[MapLayout.MAX_LEVEL+1];
    private final JToggleButton[] tools = new JToggleButton[Tool.values().length];
    private final JButton undo = button("Undo",()->undo(true)), redo=button("Redo",()->undo(false));
    private final JButton build = button("Compile to zone…",this::compile);
    private final JButton nativeView = button("Preview game model",this::showModel);
    private final JButton copy = button("Copy practice map",this::copyPractice);
    private final JLabel destination=label("",13,true,INK), guidance=label("",12,false,MUTED);
    private final TileMapPanel source;
    private LayoutTarget target;
    private MapLayout baseline;
    private final boolean patch;
    private String title = "River terrace";
    private Path path;

    public LayoutDesigner(JFrame owner, TileMapPanel source) {
        this(owner,source,null);
    }

    LayoutDesigner(JFrame owner,TileMapPanel source,LayoutTarget live) {
        super(owner,live==null?"Map designer":"Edit elevation",true);
        this.source=source;
        target=live;
        patch=live!=null;
        setName("layoutDesigner");
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter(){
            @Override public void windowClosing(WindowEvent e) { closeEditor(); }
        });
        baseline=patch ? live.elevation.layout() : MapLayout.example();
        if(patch){
            title="Map "+live.zone+"    /    Region "+live.region;
            build.setText("Apply changes…");
            tiles.setListData(java.util.Arrays.stream(TilePalette.brushes())
                .filter(t->t!=TilePalette.TALL_GRASS).toArray(TilePalette[]::new));
        }
        canvas=new LayoutCanvas(baseline.copy(),this::refresh,this::sample,status::setText);
        if(patch){
            canvas.original=baseline;
            canvas.patch=live.elevation;
            canvas.showGrid=true;
        }
        add(header(),BorderLayout.NORTH);
        add(palette(),BorderLayout.WEST);
        add(editor(),BorderLayout.CENTER);
        add(inspector(),BorderLayout.EAST);
        JPanel footer=new JPanel(new BorderLayout(10,0));
        footer.setBorder(new EmptyBorder(4,14,4,14));
        footer.add(status);
        markers.setName("layoutMarkers");
        markers.setVisible(false);
        markers.setToolTipText("Purple circles mark NPCs. Orange squares mark warp anchors. Hover over a tile for IDs.");
        markers.addActionListener(e->updateMarkers());
        footer.add(markers,BorderLayout.EAST);
        add(footer,BorderLayout.SOUTH);
        key("control Z",()->undo(true));
        key("control Y",()->undo(false));
        if(patch) {
            key("control S",()->{if(build.isEnabled())compile();});
            palette.setSelectedIndex(1);
            key("ESCAPE",this::closeEditor);
        } else {
            key("control S",()->save(false));
            key("control O",this::open);
        }
        key("F3",()->{if(target!=null)showModel();else enlarge();});
        Rectangle screen=GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        setSize(Math.min(1350,screen.width-24),Math.min(840,screen.height-42));
        setMinimumSize(new Dimension(Math.min(920,getWidth()),Math.min(570,getHeight())));
        setLocationRelativeTo(owner);
        refresh();
    }

    void showDesign(LayoutTarget live, boolean practice, String problem) {
        target=live;
        markers.setVisible(live!=null);
        updateMarkers();
        copy.setVisible(practice);
        build.setEnabled(live!=null && (!patch || dirty()));
        nativeView.setEnabled(live!=null);
        destination.setText(live!=null ? live.label : "No destination selected");
        guidance.setText(live==null ? "<html><body style='width:192px'>" + ctrmap.Ui.html(problem)
            + " Reopen Design map to return here.</body></html>"
            : "<html><body style='width:192px'>Compiling replaces this region and packs the workspace. Use a working copy of your game.</body></html>");
        if(patch) {
            guidance.setText("<html><body style='width:192px'>Door warps follow the floor just south of them. Review other events and props after applying.</body></html>");
            status.setText("Choose a level and paint. Right-click samples the floor. The preview uses the selected region.");
        }
        setVisible(true);
    }

    private void updateMarkers() {
        boolean show=target!=null && markers.isSelected();
        canvas.anchors = show ? target.anchors : java.util.Collections.emptyList();
        status.setText(show ? "Purple circles mark NPCs. Orange squares mark warp anchors. Hover for IDs."
                            : "Right-click to sample a tile.");
        canvas.repaint();
    }

    private JButton button(String text,Runnable action) {
        JButton b=new JButton(text);
        b.setFocusable(false);
        b.addActionListener(e->action.run());
        return b;
    }

    private void key(String key,Runnable action) {
        getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(key),key);
        getRootPane().getActionMap().put(key,new AbstractAction(){
            @Override public void actionPerformed(ActionEvent e) {action.run();}
        });
    }

    private JPanel header() {
        JPanel panel=new JPanel(new BorderLayout(20,0));
        panel.setBackground(INK);
        panel.setBorder(new EmptyBorder(10,16,10,12));
        panel.add(label(patch?"Elevation":"Map designer",18,true,new Color(0x7ce1c1)),BorderLayout.WEST);
        panel.add(name);
        JPanel files=new JPanel(new FlowLayout(FlowLayout.RIGHT,6,0));
        files.setOpaque(false);
        if(patch){
            files.add(button("Reset changes",()->{if(leave())canvas.replace(baseline.copy());}));
            files.add(button("Close",this::closeEditor));
            panel.add(files,BorderLayout.EAST);
            return panel;
        }
        files.add(button("New",()->replace(new MapLayout(),"Untitled",null)));
        files.add(button("Example",()->replace(MapLayout.example(),"River terrace",null)));
        files.add(copy);
        files.add(button("Open…",this::open));
        files.add(button("Save as…",()->save(true)));
        JButton save=button("Save layout",()->save(false));
        save.setBackground(new Color(0x7ae0c0));
        save.setForeground(INK);
        files.add(save);
        panel.add(files,BorderLayout.EAST);
        return panel;
    }

    private JComponent palette() {
        palette.setPreferredSize(new Dimension(241,400));
        palette.setName("designLayers");
        tiles.setFixedCellHeight(33);
        tiles.setName("terrainPalette");
        tiles.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        tiles.setCellRenderer(new DefaultListCellRenderer(){
            @Override public Component getListCellRendererComponent(JList<?> list,Object value,int i,boolean chosen,boolean focus) {
                JLabel cell=(JLabel)super.getListCellRendererComponent(list,value,i,chosen,focus);
                TilePalette tile=(TilePalette)value;
                String label=tile.label.replace(" (wild Pokemon)","").replace(" (cycling road)","");
                cell.setText(label);
                cell.setBorder(new EmptyBorder(2,10,2,3));
                cell.setIconTextGap(10);
                cell.setIcon(new Icon(){
                    @Override public int getIconWidth(){return 23;}
                    @Override public int getIconHeight(){return 23;}
                    @Override public void paintIcon(Component c,Graphics g,int x,int y) {
                        LayoutCanvas.drawTile(g,tile,x,y,23,0,0);
                    }
                });
                return cell;
            }
        });
        tiles.addListSelectionListener(e->{
            if (tiles.getSelectedValue()!=null) canvas.terrain=tiles.getSelectedValue();
        });
        tiles.setSelectedValue(canvas.terrain,true);
        palette.addTab("Terrain",new JScrollPane(tiles));
        JPanel elevations=new JPanel(new BorderLayout(0,14));
        elevations.setBorder(new EmptyBorder(14,12,14,12));
        JPanel buttons=new JPanel(new GridLayout(0,1,4,6));
        ButtonGroup group=new ButtonGroup();
        for (int i=0;i<levels.length;i++) {
            final int level=i;
            levels[i]=new JToggleButton(patch?"Level "+i:"Level " + i + "      " + (18*i) + " units");
            if(patch) {
                levels[i].setIconTextGap(9);
                levels[i].setIcon(new Icon(){
                    @Override public int getIconHeight() { return 14; }
                    @Override public int getIconWidth() { return 22; }
                    @Override public void paintIcon(Component c,Graphics g,int x,int y) {
                        g.setColor(LayoutCanvas.levelColor(level));
                        g.fillRoundRect(x,y,22,14,6,6);
                        g.setColor(new Color(18,42,69,60));
                        g.drawRoundRect(x,y,21,13,6,6);
                    }
                });
            }
            levels[i].setSelected(i==canvas.elevation);
            levels[i].addActionListener(e->canvas.elevation=level);
            buttons.add(levels[i]);
            group.add(levels[i]);
        }
        elevations.add(buttons,BorderLayout.NORTH);
        JLabel tip=label("<html><body style='width:143px'>Paint a level to create a plateau. The compiler adds cliff faces along the edges.<br><br>Paint stairs on the higher tile beside a lower tile. A building moves with its entire footprint.</body></html>",13,false,MUTED);
        if(patch) tip.setText("<html><body style='width:143px'>Each step moves the floor by 18 units. Hover to see the original height.<br><br>Grey tiles are protected. Orange borders show edits.<br><br>Use Terrain to add stairs between levels.</body></html>");
        tip.setVerticalAlignment(SwingConstants.TOP);
        elevations.add(tip);
        palette.addTab("Height",elevations);
        JPanel assets=new JPanel(new BorderLayout(0,5));
        assets.setBorder(new EmptyBorder(8,7,8,7));
        objects.setFixedCellHeight(31);
        objects.setName("layoutObjects");
        objects.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        objects.addListSelectionListener(e->{
            if (objects.getSelectedValue()!=null) {
                canvas.object=objects.getSelectedValue();
                erase.setSelected(false);
                canvas.erase=false;
            }
        });
        erase.addActionListener(e->canvas.erase=erase.isSelected());
        search.putClientProperty("JTextField.placeholderText","Find a house, tree, sign…");
        search.getDocument().addDocumentListener(new javax.swing.event.DocumentListener(){
            public void changedUpdate(javax.swing.event.DocumentEvent e){filter();}
            public void insertUpdate(javax.swing.event.DocumentEvent e){filter();}
            public void removeUpdate(javax.swing.event.DocumentEvent e){filter();}
        });
        filter();
        assets.add(search,BorderLayout.NORTH);
        assets.add(new JScrollPane(objects));
        assets.add(erase,BorderLayout.SOUTH);
        if(!patch)palette.addTab("Objects",assets);
        palette.addChangeListener(e->{
            canvas.layer=Layer.values()[palette.getSelectedIndex()];
            for (JToggleButton tool:tools) tool.setEnabled(canvas.layer!=Layer.OBJECT);
            status.setText(canvas.layer==Layer.OBJECT ? "Select an object, then click its top-left tile on flat ground."
                : "Right-click to sample a tile.");
            canvas.repaint();
        });
        return palette;
    }

    private void filter() {
        String q=search.getText().toLowerCase(Locale.ROOT).trim();
        catalog.clear();
        canvas.object=null;
        for (BuildingCatalog.Entry e:BuildingCatalog.entries())
            if (!e.auto && (e.name+" "+e.kind).toLowerCase(Locale.ROOT).contains(q)) catalog.addElement(e);
        if (!catalog.isEmpty()) objects.setSelectedIndex(0);
    }

    private JComponent editor() {
        JPanel panel=new JPanel(new BorderLayout());
        JPanel bar=new JPanel(new FlowLayout(FlowLayout.LEFT,5,7));
        bar.setBackground(Color.WHITE);
        ButtonGroup group=new ButtonGroup();
        String[] names={"Brush","Rectangle","Fill"};
        for (Tool t:Tool.values()) {
            JToggleButton b=new JToggleButton(names[t.ordinal()]);
            b.setSelected(t==canvas.tool);
            b.setFocusable(false);
            b.setMargin(new Insets(4,8,4,8));
            b.addActionListener(e->canvas.tool=t);
            bar.add(b); group.add(b); tools[t.ordinal()]=b;
        }
        bar.add(undo); bar.add(redo);
        JCheckBox grid=new JCheckBox("Grid");
        grid.setSelected(canvas.showGrid);
        grid.setOpaque(false);
        grid.addActionListener(e->{canvas.showGrid=grid.isSelected();canvas.repaint();});
        bar.add(grid);
        bar.add(button("−",()->canvas.zoom(-3)));
        bar.add(button("+",()->canvas.zoom(3)));
        bar.add(button("Fit",()->canvas.zoom(0)));
        JScrollPane toolbar=new JScrollPane(bar,ScrollPaneConstants.VERTICAL_SCROLLBAR_NEVER,ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        toolbar.setBorder(null);
        toolbar.setPreferredSize(new Dimension(10,52));
        toolbar.getViewport().setBackground(Color.WHITE);
        panel.add(toolbar,BorderLayout.NORTH);
        JScrollPane scroll=new JScrollPane(canvas);
        scroll.setBorder(null);
        scroll.getViewport().setBackground(new Color(0xe4ebf2));
        scroll.getVerticalScrollBar().setUnitIncrement(32);
        scroll.getHorizontalScrollBar().setUnitIncrement(32);
        panel.add(scroll);
        return panel;
    }

    private JPanel inspector() {
        JPanel right=new JPanel(new BorderLayout(0,10));
        right.setPreferredSize(new Dimension(315,400));
        right.setBorder(new EmptyBorder(13,13,12,13));
        JPanel top=new JPanel(new BorderLayout(4,6));
        top.add(label("3D sketch",15,true,INK),BorderLayout.WEST);
        JPanel controls=new JPanel(new FlowLayout(FlowLayout.RIGHT,4,0));
        controls.add(button("Rotate",()->preview.rotate(1)));
        controls.add(button("Expand",this::enlarge));
        top.add(controls,BorderLayout.EAST);
        right.add(top,BorderLayout.NORTH);
        preview.setName("liveSketch");
        right.add(preview);
        JPanel bottom=new JPanel();
        bottom.setLayout(new BoxLayout(bottom, BoxLayout.Y_AXIS));
        build.setName("compileRegion");
        nativeView.setName("previewModel");
        build.setBackground(TEAL);
        build.setForeground(Color.WHITE);
        build.setFont(build.getFont().deriveFont(Font.BOLD));
        for (JComponent c:new JComponent[]{stats,new JSeparator(),destination,guidance,nativeView,build}) {
            c.setAlignmentX(Component.LEFT_ALIGNMENT);
            c.setMaximumSize(new Dimension(Integer.MAX_VALUE,c instanceof JButton ? 36 : c instanceof JSeparator ? 1 : 20));
            bottom.add(c);
            bottom.add(Box.createVerticalStrut(12));
        }
        guidance.setMaximumSize(new Dimension(Integer.MAX_VALUE,78));
        guidance.setPreferredSize(new Dimension(280,78));
        bottom.setPreferredSize(new Dimension(284,253));
        right.add(bottom,BorderLayout.SOUTH);
        return right;
    }

    private void sample() {
        tiles.setSelectedValue(canvas.terrain,true);
        levels[canvas.elevation].setSelected(true);
        if (canvas.layer==Layer.OBJECT) {
            BuildingCatalog.Entry picked=canvas.object;
            search.setText("");
            objects.setSelectedValue(picked,true);
            erase.setSelected(false);
        }
    }

    private void enlarge() {
        LayoutPreview large=new LayoutPreview();
        large.updateMap(canvas.layout.ground,canvas.layout.level,canvas.layout.objects);
        JDialog d=new JDialog(this,"3D sketch   ·   " + title,true);
        d.setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        d.add(large);
        JPanel controls=new JPanel();
        controls.add(button("Rotate left",()->large.rotate(-1)));
        controls.add(button("Rotate right",()->large.rotate(1)));
        d.add(controls,BorderLayout.SOUTH);
        d.setSize(Math.min(1030,getWidth()),Math.min(790,getHeight()));
        d.setLocationRelativeTo(this);
        d.setVisible(true);
    }

    private void refresh() {
        name.setText(title + (dirty() ? "  *" : ""));
        name.putClientProperty("html.disable",true);
        undo.setEnabled(canvas.canUndo());
        redo.setEnabled(canvas.canRedo());
        canvas.repaint();
        preview.updateMap(canvas.layout.ground,canvas.layout.level,canvas.layout.objects);
        int highest=0;
        for (int[] row:canvas.layout.level) for (int value:row) highest=Math.max(highest,value);
        if(patch) {
            int changed=canvas.changedTiles();
            build.setEnabled(changed>0);
            stats.setText("40 × 40     ·     "+changed+" changed     ·     Highest level "+highest);
            return;
        }
        int count=canvas.layout.objects.size();
        stats.setText("40 × 40 tiles     ·     " + (highest==0 ? "Flat" : "Levels 0–"+highest)
            + "     ·     " + count + (count==1 ? " object" : " objects"));
    }

    private void undo(boolean back) { canvas.history(back); }
    private boolean dirty() { return !canvas.layout.same(baseline); }

    private boolean save(boolean as) {
        Path result=path;
        if (as || result==null) {
            JFileChooser file=chooser();
            file.setSelectedFile(new java.io.File(file.getCurrentDirectory(),title + ".p3l"));
            if (file.showSaveDialog(this)!=JFileChooser.APPROVE_OPTION) return false;
            result=file.getSelectedFile().toPath();
            if (!result.toString().toLowerCase(Locale.ROOT).endsWith(".p3l")) result=Paths.get(result+".p3l");
            if (Files.exists(result) && JOptionPane.showConfirmDialog(this,"Replace "+result.getFileName()+"?",
                "Save layout",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION) return false;
        }
        try {
            canvas.layout.write(result);
            path=result; title=fileTitle(path); baseline=canvas.layout.copy();
            refresh();
            status.setText("Layout saved to " + path);
            return true;
        } catch (IOException problem) { error(problem); return false; }
    }

    private String fileTitle(Path file) {
        return file.getFileName().toString().replaceFirst("(?i)\\.p3l$","");
    }

    private JFileChooser chooser() {
        Path folder=path==null ? Paths.get(System.getProperty("user.home"),"Porymap3D","Layouts") : path.toAbsolutePath().getParent();
        JFileChooser file=new JFileChooser();
        if (path==null && !Files.exists(folder)) {
            try { Files.createDirectories(folder); }
            catch (IOException unavailable) { folder=Paths.get(System.getProperty("user.home")); }
        }
        if (Files.isDirectory(folder)) file.setCurrentDirectory(folder.toFile());
        file.setFileFilter(new FileNameExtensionFilter("Porymap3D layout (*.p3l)","p3l"));
        return file;
    }

    private boolean leave() {
        if (!dirty()) return true;
        if(patch)return JOptionPane.showConfirmDialog(this,"Discard changes to this region?","Elevation",
            JOptionPane.OK_CANCEL_OPTION,JOptionPane.WARNING_MESSAGE)==JOptionPane.OK_OPTION;
        int ask=JOptionPane.showConfirmDialog(this,"Save your edits to " + title + "?","Map designer",JOptionPane.YES_NO_CANCEL_OPTION);
        return ask==JOptionPane.NO_OPTION || ask==JOptionPane.YES_OPTION && save(false);
    }

    private void closeEditor() {
        if (!leave()) return;
        if (dirty()) canvas.replace(baseline.copy());
        setVisible(false);
    }

    private boolean replace(MapLayout layout,String label,Path file) {
        if (!leave()) return false;
        title=label;
        path=file;
        baseline=layout.copy();
        canvas.replace(layout);
        canvas.zoom(0);
        return true;
    }

    private void copyPractice() {
        if (source!=null && source.loaded && source.getRegionForTile(0,0)!=null) {
            if (!replace(MapLayout.fromMovement(source.getRegionForTile(0,0)),"Practice copy",null)) return;
            status.setText("Copied movement only. Set heights and place objects to replace blocked symbols.");
        }
    }

    private void open() {
        JFileChooser file=chooser();
        if (file.showOpenDialog(this)!=JFileChooser.APPROVE_OPTION) return;
        Path selected=file.getSelectedFile().toPath();
        try { replace(MapLayout.read(selected),fileTitle(selected),selected); }
        catch (IOException ex) { error(ex); }
    }

    private void error(Throwable ex) {
        JOptionPane.showMessageDialog(this,ex.toString(),"Map designer",JOptionPane.ERROR_MESSAGE);
    }

    private void showModel() {
        try { target.preview(this,canvas.layout.copy()); }
        catch (RuntimeException ex) { error(ex); }
    }

    private void compile() {
        if (target==null) return;
        String warning=target.label+"\n\nReplace all 1,600 tiles, 3D geometry, collision, extra layers and props in this region?\n"
            + "This packs the whole workspace into the selected RomFS. Work on a copy.\n"
            + "Existing NPCs, warps, triggers and encounter tables stay in place. Check them after compiling.\n"
            + "Blocked exterior doors stay blocked. Their warp heights follow the floor just south of each door.\n"
            + "Additional doors and signs can be configured during compilation.";
        if(patch) {
            int affected=0;
            for(LayoutTarget.Anchor mark:target.anchors)if(canvas.changedAt(mark.x,mark.y))affected++;
            warning=target.label+"\n\nRebuild the floor and collision on "+canvas.changedTiles()+" changed tiles?\n"
                + "Terrain labels come from movement data. Surfaces on edited tiles can look different.\n"
                + "Exterior door heights follow their south approach. Other events, props and upper layers stay in place.\n"
                + (affected>0 ? affected+" NPC or warp positions overlap these changes. Check their heights.\n" : "")
                + "\nThis packs the workspace into your working copy of the game.";
        }
        if (JOptionPane.showConfirmDialog(this,warning,patch?"Apply elevation":"Compile 3D map",JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.WARNING_MESSAGE)!=JOptionPane.OK_OPTION) return;
        if (!patch && dirty()) {
            int choice=JOptionPane.showConfirmDialog(this,"Save the editable layout file too?","Keep a layout copy",
                JOptionPane.YES_NO_CANCEL_OPTION);
            if (choice!=JOptionPane.NO_OPTION && (choice!=JOptionPane.YES_OPTION || !save(false))) return;
        }
        setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        try {
            if (target.compile(canvas.layout.copy())) {
                // A user can compile before saving a separate, reusable layout file.
                if (dirty()) baseline=canvas.layout.copy();
                setVisible(false);
            }
        } catch (Exception ex) { error(ex); }
        finally { setCursor(Cursor.getDefaultCursor()); }
    }
}
