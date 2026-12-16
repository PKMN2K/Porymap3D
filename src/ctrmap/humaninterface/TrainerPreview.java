package ctrmap.humaninterface;

import ctrmap.formats.animation.GfMotion;
import ctrmap.formats.animation.MotionData;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.util.Arrays;
import java.util.function.Consumer;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

/** Software-rendered pose viewport. Projection and picking share the same camera. */
public final class TrainerPreview extends JPanel {
    private static final Color BACK = new Color(0x142738), INK = new Color(0x0c1b29);
    private static final Color BONE = new Color(0x56dbbd), LIGHT = new Color(0xb4fff1);
    private static final Color HOT = new Color(0xffac5c), WHITE = new Color(0xecfaff);
    private static final Color GUIDE = new Color(0x77a4bc), HINT = new Color(0xacc6d3);
    private static final BasicStroke DASH = new BasicStroke(1.3f, BasicStroke.CAP_ROUND,
            BasicStroke.JOIN_ROUND, 1, new float[]{3, 4}, 0);
    private GfMotion.Skeleton rig;
    private MotionData action;
    private Consumer<String> listener;
    private double[][] world, screen;
    private Integer[] depth;
    private boolean[] guide;
    private double yaw, pitch, zoom, height, floor, radius, scale, panX, panY;
    private int selected = -1, hover = -1, head = -1;
    private double headRadius;

    public TrainerPreview() {
        setOpaque(true);
        setBackground(BACK);
        setPreferredSize(new Dimension(480, 420));
        resetCamera();
        MouseAdapter mouse = new MouseAdapter() {
            private Point start, last;
            private boolean drag, pan;

            @Override public void mousePressed(MouseEvent e) {
                last = start = e.getPoint();
                drag = false;
                pan = e.isShiftDown() || !SwingUtilities.isLeftMouseButton(e);
            }
            @Override public void mouseDragged(MouseEvent e) {
                if (start == null || (!drag && start.distance(e.getPoint()) < 4)) return;
                drag = true;
                hover = -1;
                int dx = e.getX() - last.x, dy = e.getY() - last.y;
                if (pan) {
                    panX += dx;
                    panY += dy;
                } else {
                    yaw += dx * 0.012;
                    pitch = Math.max(-1.48, Math.min(1.48, pitch + dy * 0.009));
                }
                last = e.getPoint();
                setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
                repaint();
            }
            @Override public void mouseReleased(MouseEvent e) {
                if (start != null && !drag && !pan) {
                    int i = pick(e.getPoint());
                    if (e.getClickCount() == 2) resetCamera();
                    else if (i >= 0) {
                        selected = i;
                        if (listener != null) listener.accept(rig.names[i]);
                    }
                }
                start = null;
                mouseMoved(e);
                repaint();
            }
            @Override public void mouseMoved(MouseEvent e) {
                int i = pick(e.getPoint());
                if (hover != i) {
                    hover = i;
                    repaint();
                }
                setCursor(Cursor.getPredefinedCursor(i < 0 ? Cursor.DEFAULT_CURSOR : Cursor.HAND_CURSOR));
            }
            @Override public void mouseExited(MouseEvent e) {
                hover = -1;
                repaint();
            }
            @Override public void mouseWheelMoved(MouseWheelEvent e) {
                zoom = Math.max(.24, Math.min(5, zoom * Math.pow(1.12, -e.getPreciseWheelRotation())));
                repaint();
            }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
        addMouseWheelListener(mouse);
    }

    private void resetCamera() {
        yaw = -.46;
        pitch = .19;
        zoom = 1;
        panX = panY = 0;
    }

    public void onSelect(Consumer<String> listener) {
        this.listener = listener;
    }

    public void showPose(GfMotion.Skeleton rig, MotionData action, int frame, String selectedJoint) {
        boolean changed = this.rig != rig;
        boolean fit = changed || this.action != action;
        this.rig = rig;
        this.action = action;
        selected = -1;
        if (changed) {
            hover = -1;
            head = -1;
            headRadius = 0;
            resetCamera();
        }
        if (rig != null) {
            int n = rig.names.length;
            if (changed) {
                world = new double[n][12];
                screen = new double[n][3];
                depth = new Integer[n];
                guide = new boolean[n];
                for (int i = 0; i < n; i++) {
                    depth[i] = i;
                    String name = rig.names[i];
                    guide[i] = rig.parents[i] <= 0 || name.startsWith("loc_") || name.startsWith("pc_")
                            || name.contains("Bag") || name.contains("FJ") || name.endsWith("EX")
                            || name.equals("Cap") || name.equals("Hair");
                    if (name.equals("Head")) {
                        head = i;
                        headRadius = Math.abs(rig.rest[i][6]) * 2.5;
                    }
                    if (name.equals("loc_head") && rig.parents[i] == head)
                        headRadius = Math.abs(rig.rest[i][6]) * .5;
                }
            }
            for (int i = 0; i < n; i++) if (rig.names[i].equals(selectedJoint)) selected = i;
            if (fit) fitCamera();
            pose(action == null ? -1 : Math.max(0, Math.min(frame, action.frames - 1)));
        }
        repaint();
    }

    // Local affine rows in Rz Ry Rx S order. Parents precede children in a GF1 skeleton.
    private void pose(int frame) {
        for (int i = 0; i < world.length; i++) {
            float[][] track = frame < 0 ? null : action.tracks.get(rig.names[i]);
            float[] t = track == null ? rig.rest[i] : track[frame];
            double cx = Math.cos(t[3]), sx = Math.sin(t[3]), cy = Math.cos(t[4]), sy = Math.sin(t[4]);
            double cz = Math.cos(t[5]), sz = Math.sin(t[5]);
            double[] m = world[i];
            m[0] = cz*cy*t[0]; m[1] = (cz*sy*sx - sz*cx)*t[1]; m[2] = (cz*sy*cx + sz*sx)*t[2]; m[3] = t[6];
            m[4] = sz*cy*t[0]; m[5] = (sz*sy*sx + cz*cx)*t[1]; m[6] = (sz*sy*cx - cz*sx)*t[2]; m[7] = t[7];
            m[8] = -sy*t[0];   m[9] = cy*sx*t[1];              m[10] = cy*cx*t[2];             m[11] = t[8];
            if (rig.parents[i] < 0) continue;
            double[] p = world[rig.parents[i]];
            // IK targets use model-space translation in motion data, local translation at rest.
            boolean target = track != null && (rig.flags[i] & 8) != 0;
            for (int col = 0; col < (target ? 3 : 4); col++) {
                double x = m[col], y = m[col+4], z = m[col+8];
                for (int r = 0; r <= 8; r += 4)
                    m[r+col] = p[r]*x + p[r+1]*y + p[r+2]*z + (col == 3 ? p[r+3] : 0);
            }
        }
    }

    // Use one framing for the entire action. Stowed props may sit far outside the body.
    private void fitCamera() {
        floor = 0;
        double top = 1;
        radius = .5;
        int steps = action == null ? -1 : Math.min(24, action.frames - 1);
        for (int f = -1; f <= steps; f++) {
            pose(f < 0 ? -1 : f * (action.frames - 1) / steps);
            for (int i = 0; i < world.length; i++) {
                if (rig.names[i].startsWith("pc_")) continue;
                double[] m = world[i];
                floor = Math.min(floor, m[7]);
                top = Math.max(top, m[7]);
                if (i == head) top = Math.max(top, m[7] + headRadius * (1 + m[4]));
                radius = Math.max(radius, Math.hypot(m[3], m[11]));
            }
        }
        height = top - floor;
    }

    private int pick(Point point) {
        if (rig == null) return -1;
        double best = 121;
        int result = -1;
        for (int i : depth) {
            double d = point.distanceSq(screen[i][0], screen[i][1]);
            if (d <= best) {
                best = d;
                result = i;
            }
        }
        return result;
    }

    private void project(double x, double y, double z, double[] out) {
        double forward = z*Math.cos(yaw) - x*Math.sin(yaw);
        y -= floor + height*.5;
        out[0] = getWidth()*.5 + panX + (x*Math.cos(yaw) + z*Math.sin(yaw))*scale;
        out[1] = getHeight()*.48 + panY + (forward*Math.sin(pitch) - y*Math.cos(pitch))*scale;
        out[2] = y*Math.sin(pitch) + forward*Math.cos(pitch);
    }

    @Override protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        int w = getWidth(), h = getHeight();
        if (w < 2 || h < 2) return;
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setPaint(new GradientPaint(0, 0, BACK, 0, h, INK));
            g.fillRect(0, 0, w, h);
            g.setFont(getFont().deriveFont(Font.PLAIN, 12f));
            if (rig == null) {
                String s = "Open a trainer to preview the skeleton";
                g.setColor(HINT);
                g.drawString(s, (w - g.getFontMetrics().stringWidth(s))/2, h/2);
                return;
            }
            scale = zoom * Math.min(.85 * w / (2 * radius), .78 * h / height);
            drawFloor(g);
            if (head >= 0 && headRadius > 0) drawHead(g);
            for (int i = 0; i < world.length; i++) {
                double[] m = world[i];
                project(m[3], m[7], m[11], screen[i]);
            }
            Arrays.sort(depth, (a, b) -> Double.compare(screen[a][2], screen[b][2]));
            for (int i : depth) if (guide[i]) drawBone(g, i);
            for (int i : depth) if (!guide[i]) drawBone(g, i);
            for (int i : depth) {
                double[] p = screen[i];
                double size = guide[i] ? 2.4 : rig.names[i].contains("Finger") ? 1.8 : 3.6;
                dot(g, p, size + 1.3, INK);
                dot(g, p, size, guide[i] ? GUIDE : WHITE);
            }
            if (selected >= 0) {
                drawBone(g, selected);
                dot(g, screen[selected], 7, INK);
                dot(g, screen[selected], 5, HOT);
            }
            if (hover >= 0 && hover != selected) dot(g, screen[hover], 5, BONE);
            int label = hover < 0 ? selected : hover;
            if (label >= 0) drawLabel(g, label);
            axes(g);
            String hint = w > 410 ? "Drag to orbit   ·   Scroll to zoom   ·   Double-click to reset" : "Drag to orbit   ·   Scroll to zoom";
            if (g.getFontMetrics().stringWidth(hint) + 30 < w) {
                g.setColor(HINT);
                g.drawString(hint, (w - g.getFontMetrics().stringWidth(hint))/2, h - 14);
            }
        } finally {
            g.dispose();
        }
    }

    private static void dot(Graphics2D g, double[] p, double r, Color c) {
        g.setColor(c);
        g.fill(new Ellipse2D.Double(p[0] - r, p[1] - r, r*2, r*2));
    }

    // A wire sphere shows the head's orientation even when the joint has no visible children.
    private void drawHead(Graphics2D g) {
        double[] m = world[head], center = new double[3], point = new double[3];
        double x = m[3] + headRadius*m[0], y = m[7] + headRadius*m[4], z = m[11] + headRadius*m[8];
        project(x, y, z, center);
        double r = headRadius * scale;
        Ellipse2D circle = new Ellipse2D.Double(center[0]-r, center[1]-r, 2*r, 2*r);
        g.setColor(new Color(86, 219, 189, 16));
        g.fill(circle);
        g.setColor(head == selected ? HOT : new Color(86, 219, 189, 155));
        g.draw(circle);
        // GF1 trainer heads use local X toward the crown and local Z toward the face.
        g.setColor(new Color(112, 228, 208, 118));
        for (int axis = 0; axis < 2; axis++) {
            Path2D arc = new Path2D.Double();
            for (int i = 0; i <= 32; i++) {
                double a = i * Math.PI / 32;
                double u = headRadius * Math.cos(a), v = headRadius * Math.sin(a);
                project(x + u*m[axis] + v*m[2], y + u*m[4+axis] + v*m[6], z + u*m[8+axis] + v*m[10], point);
                if (i == 0) arc.moveTo(point[0], point[1]);
                else arc.lineTo(point[0], point[1]);
            }
            g.draw(arc);
        }
    }

    private void drawFloor(Graphics2D g) {
        double step = height / 8;
        double[] a = new double[3], b = new double[3];
        for (int i = -7; i <= 7; i++) {
            g.setColor(new Color(97, 160, 181, i == 0 ? 86 : 48 - Math.abs(i)*5));
            for (int j = 0; j < 2; j++) {
                double x = j == 0 ? i*step : -8*step, z = j == 0 ? -8*step : i*step;
                project(x, 0, z, a);
                project(j == 0 ? x : -x, 0, j == 0 ? -z : z, b);
                g.draw(new Line2D.Double(a[0], a[1], b[0], b[1]));
            }
        }
        project(0, 0, 0, a);
        double r = step*scale*2.2, y = r*Math.abs(Math.sin(pitch));
        Ellipse2D ring = new Ellipse2D.Double(a[0]-r, a[1]-y, 2*r, 2*y);
        g.setColor(new Color(86, 219, 189, 12));
        g.fill(ring);
        g.setColor(new Color(86, 219, 189, 104));
        g.draw(ring);
    }

    private void drawBone(Graphics2D g, int i) {
        int parent = rig.parents[i];
        if (parent < 0) return;
        double[] a = screen[parent], b = screen[i];
        double dx = b[0] - a[0], dy = b[1] - a[1], length = Math.hypot(dx, dy);
        if (length < 1) return;
        if (guide[i] && i != selected) {
            Stroke old = g.getStroke();
            g.setStroke(DASH);
            g.setColor(GUIDE);
            g.draw(new Line2D.Double(a[0], a[1], b[0], b[1]));
            g.setStroke(old);
            return;
        }
        double width = Math.max(1.3, Math.min(7.5, length*.115));
        double x = a[0]+dx*.25, y = a[1]+dy*.25;
        for (int sign : new int[]{1, -1}) {
            Path2D face = new Path2D.Double();
            face.moveTo(a[0], a[1]);
            face.lineTo(x-sign*dy*width/length, y+sign*dx*width/length);
            face.lineTo(b[0], b[1]);
            face.closePath();
            g.setColor(i == selected ? HOT : sign > 0 ? LIGHT : BONE);
            g.fill(face);
        }
    }

    private void drawLabel(Graphics2D g, int i) {
        double[] p = screen[i];
        if (p[0] < 0 || p[0] > getWidth() || p[1] < 0 || p[1] > getHeight()) return;
        Graphics2D label = (Graphics2D) g.create();
        label.setFont(g.getFont().deriveFont(Font.BOLD));
        String name = rig.names[i];
        int w = label.getFontMetrics().stringWidth(name) + 18;
        int sign = p[0] > getWidth()*.5 ? 1 : -1;
        if (p[0]+sign*(w+38) > getWidth() || p[0]+sign*(w+38) < 0) sign = -sign;
        int x = (int)p[0] + sign*32 - (sign < 0 ? w : 0);
        int y = Math.min(getHeight()-50, Math.max(8, (int)p[1]-32));
        Color color = i == selected ? HOT : BONE;
        label.setColor(color);
        label.draw(new Line2D.Double(p[0], p[1], sign < 0 ? x+w : x, y+11));
        label.fillRoundRect(x, y, w, 22, 10, 10);
        label.setColor(INK);
        label.drawString(name, x+9, y+15);
        label.dispose();
    }

    private void axes(Graphics2D g) {
        double[] origin = new double[3], tip = new double[3];
        project(0, 0, 0, origin);
        Color[] colors = {new Color(0xff907e), BONE, new Color(0x7fbdff)};
        for (int i = 0; i < 3; i++) {
            project(i == 0 ? 1 : 0, i == 1 ? 1 : 0, i == 2 ? 1 : 0, tip);
            double dx = (tip[0]-origin[0])/scale, dy = (tip[1]-origin[1])/scale;
            g.setColor(colors[i]);
            g.draw(new Line2D.Double(43, 46, 43+20*dx, 46+20*dy));
            g.drawString("XYZ".substring(i, i+1), (int)(39+29*dx), (int)(50+29*dy));
        }
    }
}
