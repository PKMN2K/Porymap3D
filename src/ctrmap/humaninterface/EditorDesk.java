package ctrmap.humaninterface;

import ctrmap.formats.tilemap.Tilemap;
import ctrmap.formats.tilemap.TileTemplate;
import ctrmap.util.Bytes;

import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.util.function.IntConsumer;
import javax.swing.*;
import javax.swing.border.EmptyBorder;

/** Window navigation and status. Original game editors still own their documents and writer. */
public final class EditorDesk {
    public static final Color INK = new Color(0x172d48), MUTED = new Color(0x53687e),
        TEAL = new Color(0x087d79), PAPER = new Color(0xf5f8fb), RULE = new Color(0xd5dfe9);
    private final JLabel title = label("", 15, true, Color.WHITE);
    private final JLabel kind = label("", 12, true, new Color(0x85dfcb));
    private final JLabel info = label("", 12, false, MUTED);
    private final JLabel size = label("", 12, true, INK);
    private final JLabel zoom = label("", 12, true, INK);
    private final JLabel coordinates = label("", 12, true, INK);
    private final JLabel saveState = label("", 12, false, Color.WHITE);
    private final JButton save = button("Save", null);
    private final JPanel list = new JPanel(new BorderLayout());
    private final JCheckBox symbols = new JCheckBox("Symbols", true);
    private final MapBrowser zones, practiceList;
    private final TileMapPanel map;
    private final TileEditForm form;
    private final JPanel practiceHelp;
    private final JButton reset;
    private final JComboBox<String> examples = new JComboBox<>(PracticeMaps.NAMES);
    private final JFrame frame;
    private boolean practice;
    private String caption;
    private int practiceIndex = -1;
    private final Timer confirm;

    public static void theme() {
        try {
            UIManager.setLookAndFeel("com.formdev.flatlaf.FlatLightLaf");
        } catch (Exception noFlatLaf) {
            System.err.println("Using standard Swing theme: " + noFlatLaf);
        }
        UIManager.put("Component.accentColor", TEAL);
        UIManager.put("Component.focusWidth", 1);
        UIManager.put("Component.focusColor", TEAL);
        UIManager.put("Component.arc", 8);
        UIManager.put("Button.arc", 8);
        UIManager.put("Button.minimumWidth", 32);
        UIManager.put("TabbedPane.underlineColor", TEAL);
        UIManager.put("TabbedPane.focusColor", new Color(0xe1f4f0));
        UIManager.put("TabbedPane.selectedBackground", Color.WHITE);
        UIManager.put("TabbedPane.tabHeight", 35);
        UIManager.put("TabbedPane.tabInsets", new Insets(4,12,4,12));
        UIManager.put("CheckBox.icon.selectedBackground", TEAL);
        UIManager.put("CheckBox.icon.selectedBorderColor", TEAL);
        UIManager.put("Panel.background", PAPER);
        UIManager.put("ToolBar.background", Color.WHITE);
        UIManager.put("Label.foreground", INK);
        UIManager.put("Button.foreground", INK);
        UIManager.put("SplitPane.dividerSize", 5);
        UIManager.put("SplitPane.background", RULE);
        UIManager.put("ScrollBar.width", 12);
        UIManager.put("ScrollBar.thumbArc", 10);
        UIManager.put("ScrollBar.thumbInsets", new Insets(2,2,2,2));
    }

    public EditorDesk(JFrame frame, JPanel world, TileMapPanel map, TileEditForm form,
            MapBrowser browser, Runnable open, Runnable store, IntConsumer choose, Runnable restore, Runnable design, Runnable animate) {
        this.map = map;
        this.form = form;
        this.frame = frame;
        this.zones = browser;
        this.practiceList = new MapBrowser(examples, () -> practiceIndex);
        examples.addActionListener(e -> {
            int n = examples.getSelectedIndex();
            if (practice && n >= 0 && n != practiceIndex) choose.accept(n);
        });
        title.putClientProperty("html.disable", true);
        title.setName("activeMap");
        confirm = new Timer(3000, e -> saveState.setText(""));
        confirm.setRepeats(false);
        frame.add(header(open, store, design, animate), BorderLayout.NORTH);
        reset = button("Reset map", restore);
        reset.setToolTipText("Return this practice map to its original layout");
        practiceHelp = tips();
        list.setBackground(PAPER);
        list.setPreferredSize(new Dimension(216, 360));
        world.add(list, BorderLayout.WEST);
        world.add(status(), BorderLayout.SOUTH);
        map.setBackground(new Color(0xe4eaf0));
        map.addPropertyChangeListener("mapScale", e -> refresh());
        map.addMouseMotionListener(new MouseMotionAdapter() {
            @Override public void mouseMoved(MouseEvent e) { cursor(e); }
            @Override public void mouseDragged(MouseEvent e) { cursor(e); }
        });
        map.addMouseListener(new MouseAdapter() {
            @Override public void mouseExited(MouseEvent e) { cursor(null); }
        });
    }

    public void mode(boolean demo, boolean oras) {
        practice = demo;
        zones.setOras(!demo && oras);
        list.removeAll();
        list.add(demo ? practiceList : zones, BorderLayout.CENTER);
        if (demo) list.add(practiceHelp, BorderLayout.SOUTH);
        list.revalidate();
        list.repaint();
        kind.setText(demo ? "PRACTICE" : oras ? "ORAS" : "X / Y");
        save.setText(demo ? "Save practice" : "Save workspace");
        symbols.setEnabled(oras || demo);
        map.showSymbols = (demo || oras) && symbols.isSelected();
        map.practiceView = demo;
        map.repaint();
        if (!demo) practiceIndex = -1;
    }

    public void reveal(int id) { zones.reveal(id); }

    public void search() { (practice ? practiceList : zones).focusSearch(); }

    public void active(String name, int index) {
        caption = name;
        if (practice) {
            practiceIndex = index;
            practiceList.refresh();
        } else zones.refresh();
        confirm.stop();
        saveState.setText("");
        refresh();
        cursor(null);
    }

    public void saved() {
        refresh();
        saveState.setText(practice ? "Practice saved" : "Workspace saved");
        confirm.restart();
    }

    public void refresh() {
        boolean dirty = practice && PracticeMaps.dirty(map);
        String name = (caption == null ? "Select a map" : caption) + (dirty ? "  *" : "");
        if (!name.equals(title.getText())) {
            title.setText(name);
            frame.setTitle("Porymap3D  |  " + name);
        }
        if (dirty) saveState.setText("");
        size.setText(map.loaded ? map.width + " × " + map.height + " tiles" : "No map");
        zoom.setText(Math.round(map.tilemapScale*100) + "%");
    }

    private void cursor(MouseEvent e) {
        if (map.loaded && e != null) {
            Point p = map.imageOrigin();
            int x = (int)Math.floor((e.getX()-p.x) / (map.tilemapScale*10));
            int y = (int)Math.floor((e.getY()-p.y) / (map.tilemapScale*10));
            if (x >= 0 && y >= 0 && x < map.width && y < map.height) {
                coordinates.setText("X  " + x + "     Y  " + y);
                Tilemap region = map.getRegionForTile(x,y);
                if (region != null) {
                    int b = Bytes.ba2int(region.getTileData(x % 40,y % 40));
                    TileTemplate t = form.tileset.getTemplate(b);
                    info.setText(t.name + "      " + String.format("%02X  %02X  %02X  %02X",
                        b >>> 24, b >>> 16 & 255, b >>> 8 & 255, b & 255));
                } else info.setText("Outside region");
                return;
            }
        }
        coordinates.setText("");
        info.setText(practice ? "Practice edits stay separate from your game." :
            map.loaded ? "Movement view   •   Use Terrain to edit the 3D map" : "Choose a map from the list or press Ctrl+F to search.");
    }

    private JPanel status() {
        JPanel bar = new JPanel(new BorderLayout(12,0));
        bar.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(1,0,0,0,RULE),
            new EmptyBorder(4,16,4,12)));
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT,12,6));
        left.add(size);
        coordinates.setPreferredSize(new Dimension(105,18));
        left.add(coordinates);
        bar.add(left,BorderLayout.WEST);
        bar.add(info,BorderLayout.CENTER);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT,4,0));
        JCheckBox grid = new JCheckBox("Grid");
        grid.addActionListener(e -> {map.showGrid = grid.isSelected(); map.repaint();});
        symbols.addActionListener(e -> {map.showSymbols = symbols.isSelected(); map.repaint();});
        symbols.setToolTipText("Show the movement type with a symbol. This does not change the game's graphics.");
        right.add(symbols);
        right.add(grid);
        right.add(button("−", () -> map.zoomSteps(-1,null)));
        zoom.setPreferredSize(new Dimension(48,24));
        zoom.setHorizontalAlignment(SwingConstants.CENTER);
        right.add(zoom);
        right.add(button("+", () -> map.zoomSteps(1,null)));
        right.add(button("Fit", map::fitToWindow));
        bar.add(right,BorderLayout.EAST);
        return bar;
    }

    private JPanel header(Runnable open, Runnable store, Runnable design, Runnable animate) {
        JPanel h = new JPanel(new BorderLayout(16,0));
        h.setBorder(new EmptyBorder(9,17,9,15));
        h.setBackground(INK);
        JLabel logo = label("Porymap3D", 19, true, Color.WHITE);
        BufferedImage img = new BufferedImage(32,32, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        for (int i=2;i>=0;i--) {
            g.setColor(new Color(new int[]{0x78e2bf,0x29afa6,0x5185c3}[i]));
            g.fillPolygon(new int[]{1,16,31,16},new int[]{9+i*6,1+i*6,9+i*6,17+i*6},4);
        }
        g.dispose();
        frame.setIconImage(img);
        logo.setIcon(new ImageIcon(img));
        logo.setIconTextGap(10);
        logo.setPreferredSize(new Dimension(182,32));
        h.add(logo,BorderLayout.WEST);
        JPanel center = new JPanel(new BorderLayout(16,0));
        center.setOpaque(false);
        center.add(kind,BorderLayout.WEST);
        center.add(title,BorderLayout.CENTER);
        center.add(saveState,BorderLayout.EAST);
        h.add(center,BorderLayout.CENTER);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT,8,0));
        actions.setOpaque(false);
        JButton game = button("Open game…",open);
        game.setName("openGame");
        game.setBackground(new Color(0x304b68));
        game.setForeground(Color.WHITE);
        game.setToolTipText("Choose an extracted RomFS folder and a separate workspace (Ctrl+O)");
        JButton mapDesigner = button("Design map…",design);
        mapDesigner.setName("designMap");
        mapDesigner.setBackground(new Color(0x304b68));
        mapDesigner.setForeground(Color.WHITE);
        mapDesigner.setToolTipText("Paint a 2D layout, preview its 3D terrain and compile to ORAS");
        JButton animation = button("Animation Studio…",animate);
        animation.setName("animationStudio");
        animation.setBackground(new Color(0x304b68));
        animation.setForeground(Color.WHITE);
        animation.setToolTipText("Edit ORAS trainer actions, import from Blender and build a mod");
        actions.add(animation);
        actions.add(mapDesigner);
        actions.add(game);
        save.setName("saveMap");
        save.setBackground(new Color(0x7ae0c0));
        save.setForeground(INK);
        save.setFont(save.getFont().deriveFont(Font.BOLD));
        save.setToolTipText("Save changes (Ctrl+S)");
        save.addActionListener(e -> store.run());
        actions.add(save);
        h.add(actions,BorderLayout.EAST);
        return h;
    }

    private JPanel tips() {
        JPanel p = new JPanel(new BorderLayout(0,12));
        p.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(1,0,0,1,RULE),
            new EmptyBorder(16,15,16,15)));
        p.add(label("Practice maps",14,true,INK), BorderLayout.NORTH);
        JLabel note = label("<html>Pick a movement tile, then<br>drag to draw. Right-click to<br>sample a tile.<br><br>To edit an ORAS map, choose<br><b>Open game</b> and select a<br>copy of your RomFS.</html>",12,false,MUTED);
        p.add(note, BorderLayout.CENTER);
        p.add(reset, BorderLayout.SOUTH);
        return p;
    }

    public static JLabel label(String s, int px, boolean bold, Color c) {
        JLabel l = new JLabel(s);
        l.setForeground(c);
        l.setFont(l.getFont().deriveFont(bold?Font.BOLD:Font.PLAIN,(float)px));
        return l;
    }
    private static JButton button(String label, Runnable action) {
        JButton b = new JButton(label);
        b.setFocusable(false);
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        if (action!=null) b.addActionListener(e -> action.run());
        return b;
    }
}
