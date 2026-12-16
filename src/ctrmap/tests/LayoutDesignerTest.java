package ctrmap.tests;

import ctrmap.MapLayout;
import ctrmap.MapPainter;
import ctrmap.formats.tilemap.TilePalette;
import ctrmap.humaninterface.EditorDesk;
import ctrmap.humaninterface.LayoutDesigner;
import ctrmap.humaninterface.LayoutPreview;
import java.awt.Component;
import java.awt.Container;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.function.Predicate;
import javax.swing.AbstractButton;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JList;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;

/** Design files and the actual Swing controls without a workspace, game or GL context. */
public final class LayoutDesignerTest {
    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    private static void files() throws Exception {
        MapLayout original=MapLayout.example();
        check(original.objects.size()==9, "Missing examples");
        MapPainter.Placed house=original.objects.get(0);
        check(original.placementProblem(new MapPainter.Placed(house.e,house.tx,house.ty))!=null,"Overlapping objects");
        check(original.placementProblem(new MapPainter.Placed(house.e,39,39))!=null,"Object outside region");
        Path file=Files.createTempFile("layout-test-", ".p3l");
        try {
            original.write(file);
            MapLayout saved=MapLayout.read(file);
            check(Arrays.equals(saved.encode(), original.encode()), "Save and reopen including objects");
            check(saved.ground[12][10]==TilePalette.PATH && saved.ground[12][12]==TilePalette.GRASS,
                "Grass and path share movement bytes but must stay visually distinct");
            check(saved.level[3][2]==2 && saved.level[18][4]==0, "Heights changed");
            byte[] broken=Files.readAllBytes(file);
            broken[broken.length-1]^=1;
            Files.write(file,broken);
            try { MapLayout.read(file); throw new AssertionError("Accepted bad checksum"); }
            catch (IOException expected) { check(expected.getMessage().contains("checksum"),"Expected checksum error"); }
            MapLayout blank=new MapLayout();
            blank.fill(39,39,TilePalette.SAND,0);
            blank.fill(0,0,null,6);
            check(blank.ground[0][0]==TilePalette.SAND && blank.level[39][39]==6,"Fill per layer");
            blank.write(file);
            check(Arrays.equals(blank.encode(), MapLayout.read(file).encode()),"Replace layout");
        } finally { Files.deleteIfExists(file); }
    }

    private static Component find(Component c,Predicate<Component> match) {
        if (match.test(c)) return c;
        if (c instanceof Container) for (Component child:((Container)c).getComponents()) {
            Component hit=find(child,match);
            if (hit!=null) return hit;
        }
        return null;
    }

    private static AbstractButton button(Component root,String text) {
        AbstractButton b=(AbstractButton)find(root,c->c instanceof AbstractButton && text.equals(((AbstractButton)c).getText()));
        check(b!=null,"Missing "+text);
        return b;
    }

    private static void paint(JComponent board,int event,int x,int y,int button) {
        int cell=(Math.min(board.getWidth(),board.getHeight())-16)/40;
        check(cell>5,"Missing drawing area");
        int modifiers = event == MouseEvent.MOUSE_RELEASED ? 0 :
            java.awt.event.InputEvent.getMaskForButton(button==0 ? 1 : button);
        board.dispatchEvent(new MouseEvent(board,event,System.currentTimeMillis(),modifiers,
            (board.getWidth()-cell*40)/2+x*cell+cell/2,(board.getHeight()-cell*40)/2+y*cell+cell/2,
            1,false,button));
    }

    private static void editor() {
        EditorDesk.theme();
        JFrame frame=new JFrame();
        LayoutDesigner dialog=new LayoutDesigner(frame,null);
        try {
            dialog.setSize(1160,690);
            dialog.addNotify();
            dialog.validate();
            button(dialog,"New").doClick(0);
            JComponent board=(JComponent)find(dialog,c->"layoutCanvas".equals(c.getName()));
            JList<?> palette=(JList<?>)find(dialog,c->"terrainPalette".equals(c.getName()));
            JTabbedPane layers=(JTabbedPane)find(dialog,c->"designLayers".equals(c.getName()));
            check(palette.getSelectedValue()==TilePalette.PATH,"Default brush");
            paint(board,MouseEvent.MOUSE_PRESSED,3,2,1);
            paint(board,MouseEvent.MOUSE_DRAGGED,23,2,0);
            paint(board,MouseEvent.MOUSE_RELEASED,27,2,1);
            for (int i=3;i<=27;i++) {
                paint(board,MouseEvent.MOUSE_PRESSED,i,2,3);
                check(palette.getSelectedValue()==TilePalette.PATH,"Sparse stroke at "+i);
            }
            button(dialog,"Undo").doClick(0);
            paint(board,MouseEvent.MOUSE_PRESSED,8,2,3);
            check(palette.getSelectedValue()==TilePalette.GRASS,"Single undo");
            button(dialog,"Redo").doClick(0);
            paint(board,MouseEvent.MOUSE_PRESSED,8,2,3);
            check(palette.getSelectedValue()==TilePalette.PATH,"Redo");
            palette.setSelectedValue(TilePalette.WATER,true);
            button(dialog,"Rectangle").doClick(0);
            paint(board,MouseEvent.MOUSE_PRESSED,19,10,1);
            paint(board,MouseEvent.MOUSE_RELEASED,12,16,1);
            paint(board,MouseEvent.MOUSE_PRESSED,11,11,3);
            check(palette.getSelectedValue()==TilePalette.GRASS,"Rectangle outside");
            paint(board,MouseEvent.MOUSE_PRESSED,12,16,3);
            check(palette.getSelectedValue()==TilePalette.WATER,"Reverse rectangle");
            layers.setSelectedIndex(1);
            button(dialog,"Level 3      54 units").doClick(0);
            paint(board,MouseEvent.MOUSE_PRESSED,9,8,1);
            paint(board,MouseEvent.MOUSE_RELEASED,12,13,1);
            paint(board,MouseEvent.MOUSE_PRESSED,1,1,3);
            check(button(dialog,"Level 0      0 units").isSelected(),"Sample flat");
            paint(board,MouseEvent.MOUSE_PRESSED,11,10,3);
            check(button(dialog,"Level 3      54 units").isSelected(),"Sample raised");
            layers.setSelectedIndex(2);
            paint(board,MouseEvent.MOUSE_PRESSED,26,22,1);
            paint(board,MouseEvent.MOUSE_RELEASED,26,22,1);
            LayoutPreview preview=(LayoutPreview)find(dialog,c->"liveSketch".equals(c.getName()));
            preview.setSize(330,260);
            BufferedImage image = new BufferedImage(330,260,BufferedImage.TYPE_INT_RGB);
            for (int i=0;i<4;i++) {
                preview.rotate(1);
                java.awt.Graphics2D g=image.createGraphics();
                try { preview.paint(g); } finally { g.dispose(); }
                check(image.getRGB(165,130)!=image.getRGB(0,0),"3D preview empty");
            }
        } finally { dialog.dispose(); frame.dispose(); }
    }

    public static void main(String[] args) throws Exception {
        try {
            files();
            SwingUtilities.invokeAndWait(LayoutDesignerTest::editor);
        } catch (Throwable failure) {
            failure.printStackTrace();
            System.exit(1);
        }
        System.out.println("PASS design files, painter gestures, history, elevation and rotating preview");
        System.exit(0);
    }
}
