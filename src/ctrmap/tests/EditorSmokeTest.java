package ctrmap.tests;

import ctrmap.CtrmapMainframe;
import ctrmap.formats.tilemap.TileTemplate;
import ctrmap.humaninterface.PracticeMaps;
import ctrmap.humaninterface.TileMapPanel;
import ctrmap.util.Bytes;
import javax.swing.*;
import java.awt.*;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Predicate;

/** Launches the actual desktop in an isolated home and drives the same widgets as a user. */
public final class EditorSmokeTest {
    private static JFrame window;
    private static TileMapPanel map;
    private static int old, chosen;

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static Component find(Component c, Predicate<Component> match) {
        if (match.test(c)) return c;
        if (c instanceof Container) for (Component child : ((Container)c).getComponents()) {
            Component hit = find(child, match);
            if (hit != null) return hit;
        }
        return null;
    }
    private static Component named(String name) {
        Component hit = find(window, c -> c.isShowing() && name.equals(c.getName()));
        check(hit != null,"Missing " + name);
        return hit;
    }
    private static void press(String command) {
        AbstractButton b = (AbstractButton)find(window, c -> c.isShowing() && c instanceof AbstractButton
            && (command.equals(((AbstractButton)c).getActionCommand()) ||
                command.equalsIgnoreCase(c.getAccessibleContext().getAccessibleName()) ||
                ((AbstractButton)c).getText() != null && ((AbstractButton)c).getText().endsWith(" " + command)));
        check(b != null && b.isEnabled(), "Unavailable " + command);
        b.doClick(0);
    }
    private static void send(int event,int x,int y) {
        send(event, x, y, MouseEvent.BUTTON1);
    }
    private static void send(int event,int x,int y,int which) {
        int d = (int)Math.round(10 * map.tilemapScale);
        Point p = map.imageOrigin();
        int button = event == MouseEvent.MOUSE_DRAGGED ? MouseEvent.NOBUTTON : which;
        int modifiers = event == MouseEvent.MOUSE_RELEASED ? 0 : InputEvent.getMaskForButton(which);
        map.dispatchEvent(new MouseEvent(map,event,System.currentTimeMillis(),modifiers,
            p.x+x*d+d/2, p.y+y*d+d/2,1,false,button));
    }
    private static int at(int x,int y) {
        return Bytes.ba2int(map.getRegionForTile(x,y).getTileData(x,y));
    }
    private static void open(int i) {
        ((JList<?>)named("mapList")).setSelectedIndex(i);
        check(window.getTitle().contains(PracticeMaps.NAMES[i]),"Switch to " + i);
    }
    private static void exercise() throws Exception {
        Path home = Files.createTempDirectory("porymap-ui-");
        System.setProperty("user.home",home.toString());
        System.setProperty("java.util.prefs.userRoot",home.toString());
        CtrmapMainframe.main(new String[]{"--practice"});
        SwingUtilities.invokeAndWait(() -> {
            for (Frame f: Frame.getFrames()) if (f instanceof JFrame && f.getTitle().contains("Brookbend")) window = (JFrame)f;
            check(window != null && window.isShowing(),"Porymap3D did not open Brookbend");
            map = (TileMapPanel)find(window,c -> c instanceof TileMapPanel && c.isShowing());
            check(map != null && map.loaded,"No visible map");
            check(ctrmap.Workspace.session()==null, "Practice opened a game");
        });
        SwingUtilities.invokeAndWait(() -> {
            JTextField search = (JTextField)named("mapSearch");
            search.setText("inlet");
            check(((JList<?>)named("mapList")).getModel().getSize()==1,"Map name filter");
            search.setText("");
            open(2);
        });
        SwingUtilities.invokeAndWait(() -> {
            JTextField filter = (JTextField)named("tileFilter");
            filter.setText("Tall grass");
            JList<?> tiles = (JList<?>)named("movementTiles");
            check(tiles.getModel().getSize()==1,"Tile filter");
            tiles.setSelectedIndex(0);
            chosen = ((TileTemplate)tiles.getSelectedValue()).binary;
            check(chosen==0x04400020,"Wrong encounter brush");
            old = at(12,13);
            check(old != chosen,"Open field should start empty");
            send(MouseEvent.MOUSE_PRESSED,12,13);
            send(MouseEvent.MOUSE_RELEASED,12,13);
            send(MouseEvent.MOUSE_CLICKED,12,13);
        });
        SwingUtilities.invokeAndWait(() -> {
            check(at(12,13)==chosen,"Brush did not paint");
            check(PracticeMaps.dirty(map),"Edit did not dirty map");
            press("Undo");
            check(at(12,13)==old, "Undo failed");
            press("Redo");
            check(at(12,13)==chosen, "Redo failed");
            send(MouseEvent.MOUSE_PRESSED,4,5);
            send(MouseEvent.MOUSE_DRAGGED,10,5);
            send(MouseEvent.MOUSE_RELEASED,11,5);
        });
        SwingUtilities.invokeAndWait(() -> {
            for (int x = 4; x <= 11; x++) check(at(x,5)==chosen,"Skipped tile " + x);
            check(at(12,5)==old, "Stroke went beyond release");
            press("Undo");
            for (int x = 4; x <= 11; x++) check(at(x,5)==old,"Undo skipped tile " + x);
            check(at(12,13)==chosen,"Undo removed earlier stroke");
            press("fill");
            send(MouseEvent.MOUSE_PRESSED,20,18);
            send(MouseEvent.MOUSE_DRAGGED,21,18);
            send(MouseEvent.MOUSE_RELEASED,22,19);
        });
        SwingUtilities.invokeAndWait(() -> {
            check(at(20,18)==chosen && at(22,19)==chosen && at(23,19)==old, "Rectangle edges incorrect");
            press("Undo");
            check(at(20,18)==old && at(22,19)==old && at(12,13)==chosen, "Rectangle undo affected another stroke");
            press("Redo");
            send(MouseEvent.MOUSE_PRESSED,24,18,MouseEvent.BUTTON3);
            send(MouseEvent.MOUSE_RELEASED,24,18,MouseEvent.BUTTON3);
            send(MouseEvent.MOUSE_CLICKED,24,18,MouseEvent.BUTTON3);
            check(at(20,18)==chosen && at(22,19)==chosen, "Sample changed the previous rectangle");
            send(MouseEvent.MOUSE_PRESSED,21,19);
            send(MouseEvent.MOUSE_RELEASED,21,19);
        });
        SwingUtilities.invokeAndWait(() -> {
            check(at(21,19)==old && at(20,18)==chosen, "Rectangle did not use the sampled tile");
            press("Undo");
            check(at(21,19)==chosen, "Undo sampled rectangle");
            ((JButton)named("saveMap")).doClick(0);
            check(!PracticeMaps.dirty(map),"Save did not settle");
            open(1);
            open(2);
            check(at(20,18)==chosen && at(12,13)==chosen && !PracticeMaps.dirty(map),"Reopen did not restore edits");
            double start = map.tilemapScale;
            map.zoomSteps(1,null);
            check(map.tilemapScale>start,"Zoom did not change");
        });
        check(Files.isRegularFile(home.resolve("Porymap3D/Practice/Open-Field.p3m")), "Practice file missing");
        SwingUtilities.invokeAndWait(() -> {
            for (Window w: Window.getWindows()) if (w instanceof JDialog && w.isShowing())
                throw new AssertionError("Unexpected dialog " + ((JDialog)w).getTitle());
            window.dispose();
        });
    }

    public static void main(String[] args) {
        try {
            exercise();
            System.out.println("Desktop passed: search, continuous brush, rectangle, sample, undo/redo, save, reopen and zoom.");
            System.exit(0);
        } catch (Throwable t) {
            t.printStackTrace();
            System.exit(1);
        }
    }
}
