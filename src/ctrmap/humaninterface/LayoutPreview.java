package ctrmap.humaninterface;

import ctrmap.MapPainter.Placed;
import ctrmap.formats.tilemap.PaintedGeometry;
import ctrmap.formats.tilemap.PaintedHeights;
import ctrmap.formats.tilemap.TilePalette;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.util.Collections;
import java.util.List;
import javax.swing.JPanel;

/**
 * Orthographic sketch of the design, also usable without a game or OpenGL.
 * The terrain follows the compiler's height, water and stair conventions. The
 * catalogue gives us footprints here. Only the native builder has the models.
 */
public final class LayoutPreview extends JPanel {
    private static final int N = PaintedGeometry.DIM;
    private static final int[][] NO_RAMPS = PaintedHeights.noRamps();
    private static final double PITCH = .60, RISE = 1.13;
    private static final double SINK = PaintedGeometry.WATER_SINK / PaintedGeometry.STEP;
    private TilePalette[][] grid;
    private int[][] levels;
    private List<Placed> objects = Collections.emptyList();
    private int turn;
    private BufferedImage image;
    private boolean dirty = true;

    public LayoutPreview() {
        setBackground(new Color(0xeaf1f6));
    }

    /** Called by the editor on the event thread after changing the design. */
    public void updateMap(TilePalette[][] grid, int[][] levels, List<Placed> objects) {
        this.grid = grid;
        this.levels = levels;
        this.objects = objects == null ? Collections.emptyList() : objects;
        dirty = true;
        repaint();
    }

    public void rotate(int quarterTurns) {
        turn = Math.floorMod(turn + quarterTurns, 4);
        dirty = true;
        repaint();
    }

    @Override protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        if (grid == null || levels == null || getWidth() <= 0 || getHeight() <= 0) return;
        // Supersample the whole scene, not the individual polygons. Shared
        // edges then meet without hairline gaps between adjacent tiles.
        int w = getWidth() * 2, h = getHeight() * 2;
        if (image == null || image.getWidth() != w || image.getHeight() != h) {
            image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            dirty = true;
        }
        if (dirty) {
            Graphics2D canvas = image.createGraphics();
            try {
                canvas.setColor(getBackground());
                canvas.fillRect(0, 0, w, h);
                double unit = Math.min(w / (2.0 * N + 4), h / (2 * N * PITCH + 15));
                canvas.translate(w * .5, h * .5 + 3 * unit);
                canvas.scale(unit, unit);
                new Scene(canvas).draw();
                dirty = false;
            } finally {
                canvas.dispose();
            }
        }
        Graphics2D out = (Graphics2D) g.create();
        out.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        out.drawImage(image, 0, 0, getWidth(), getHeight(), null);
        out.dispose();
    }

    /** Turn the coordinate frame, leaving the editable layout in its original orientation. */
    private static int rotateX(int x, int y, int turn) {
        switch (turn) {
            case 1: return N - y;
            case 2: return N - x;
            case 3: return y;
            default: return x;
        }
    }

    private final class Scene {
        private final Graphics2D g;
        private final Path2D.Double shape = new Path2D.Double();

        Scene(Graphics2D g) {
            this.g = g;
        }

        void draw() {
            for (int i = 3; i > 0; i--) {
                double spread = i * .22;
                double width = N + spread, height = width * PITCH;
                polygon(new Color(0x0c16365a, true),
                        0, 2-height, width, 2, 0, 2+height, -width, 2);
            }
            // Each column occludes the columns behind it. Draw a catalogue
            // symbol once the nearest corner of its footprint has been laid.
            for (int row = 0; row <= 2 * (N - 1); row++) {
                for (int u = Math.max(0, row-N+1); u <= Math.min(row, N-1); u++) {
                    int v = row-u;
                    int x = rotateX(u, v, -turn & 3) - (turn == 2 || turn == 3 ? 1 : 0);
                    int y = rotateX(u, v, (3-turn) & 3) - (turn == 1 || turn == 2 ? 1 : 0);
                    tile(x, y, u-v, (row+1-N)*PITCH);
                }
                for (Placed p : objects) {
                    int x2 = p.tx + p.e.tilesW(), y2 = p.ty + p.e.tilesH();
                    int u = Math.max(rotateX(p.tx, p.ty, turn), rotateX(x2, y2, turn));
                    int v = Math.max(rotateX(p.tx, p.ty, (turn+3)&3), rotateX(x2, y2, (turn+3)&3));
                    if (u + v - 2 == row) object(p, u, v);
                }
            }
        }

        private void tile(int x, int y, double cx, double cy) {
            TilePalette t = grid[y][x];
            if (t == null || t == TilePalette.VOID) return;
            boolean wet = t == TilePalette.WATER || t == TilePalette.WATERFALL;
            double z = levels[y][x] - (wet ? SINK : 0);
            double top = cy - z * RISE;
            double far = top-PITCH, right = top, near = top+PITCH, left = top;
            int d = PaintedHeights.rampDir(grid, levels, NO_RAMPS, x, y);
            if (d >= 0) {
                int dx = d == 0 ? 1 : d == 1 ? -1 : 0;
                int dy = d == 2 ? 1 : d == 3 ? -1 : 0;
                int nx = x+dx, ny = y+dy;
                int foot = nx < 0 || nx >= N || ny < 0 || ny >= N ||
                        grid[ny][nx] == null || grid[ny][nx] == TilePalette.VOID ? 0 : levels[ny][nx];
                double fall = (z - foot) * RISE;
                switch ((turn + (dx == 1 ? 0 : dy == 1 ? 1 : dx == -1 ? 2 : 3)) & 3) {
                    case 0: right += fall; near += fall; break;
                    case 1: left += fall; near += fall; break;
                    case 2: left += fall; far += fall; break;
                    default: right += fall; far += fall;
                }
            }
            // Both visible cliff faces extend down to the slab. The next
            // row naturally cuts them off at the height of its own surface.
            double base = cy + 1.6;
            polygon(new Color(wet ? 0x387fa3 : 0xa88a68), cx-1,left, cx,near, cx,base+PITCH, cx-1,base);
            polygon(new Color(wet ? 0x29618c : 0x785e50), cx,near, cx+1,right, cx+1,base, cx,base+PITCH);
            int noise = x*0x9e3779b9 + y*0xc2b2ae35;
            int variant = ((noise ^ (noise >>> 16))*0x85ebca6b) >>> 28;
            Color color = t.color();
            int delta = variant / 2 - 4 + levels[y][x]*2;
            polygon(new Color(channel(color.getRed()+delta), channel(color.getGreen()+delta),
                    channel(color.getBlue()+delta)), cx,far, cx+1,right, cx,near, cx-1,left);
            if (t.descent != TilePalette.FLAT || t == TilePalette.WALKWAY || t == TilePalette.BIKE_RAIL) {
                boolean across = (t == TilePalette.STAIRS_Z) == ((turn & 1) == 0);
                for (double f = .2; f < 1; f += .4) {
                    double a = left, b = across ? far : near;
                    double c = across ? near : far, end = right;
                    double ay = a + (b-a)*f, by = c + (end-c)*f;
                    polygon(new Color(0x765237), cx-1+f,ay, cx+f,by, cx+f,by+.13, cx-1+f,ay+.13);
                }
            } else if (t == TilePalette.TALL_GRASS) {
                polygon(new Color(0x78bf60), cx-.45,top-.5, cx-.05,top-.1, cx+.43,top-.65, cx+.2,top+.15, cx-.2,top+.2);
            } else if (t == TilePalette.GRASS && variant < 2) {
                polygon(new Color(0x91d662), cx-.4,top-.15, cx-.17,top, cx+.24,top-.25, cx,top+.18);
            } else if (wet && variant < 6) {
                polygon(new Color(0x99e3f8), cx-.55,top, cx+.12,top-.09, cx+.5,top, cx-.16,top+.12);
            } else if (t == TilePalette.ROCK || t == TilePalette.CAVE) {
                polygon(new Color(0x676879), cx-.6,top, cx+.18,top-.38, cx+.5,top, cx-.12,top+.28);
            }
        }

        private int channel(int value) {
            return Math.max(0, Math.min(255, value));
        }

        private void object(Placed p, int u, int v) {
            double w = (turn & 1) == 0 ? p.e.tilesW() : p.e.tilesH();
            double h = (turn & 1) == 0 ? p.e.tilesH() : p.e.tilesW();
            double x = u-v, y = (u+v-N)*PITCH - levels[p.ty][p.tx]*RISE;
            String kind = p.e.kind;
            if (kind.endsWith("TREE") || kind.equals("BUSH")) {
                double size = Math.min(2.7, (w+h)*.35);
                x += (h-w)*.5;
                y -= (w+h)*PITCH*.5;
                polygon(new Color(0x55234f45,true), x-size,y, x,y-.5*size, x+1.25*size,y, x+.22*size,y+.52*size);
                polygon(new Color(0x875439), x-.24,y, x+.24,y, x+.24,y-size, x-.24,y-size);
                for (int i = 0; i < 2; i++) {
                    double r = size*(1-i*.24), foot = y-size*(.25+i*.56), apex = foot-r*1.4;
                    polygon(new Color(0x205b4d), x-r,foot-.34*r, x,apex, x+r,foot-.34*r, x,foot);
                    polygon(new Color(0x439263), x-r,foot-.34*r, x,apex, x,foot);
                }
                return;
            }
            boolean house = p.e.enterable() || kind.equals("A_BUILDING") || kind.equals("HOUSE");
            double height = house ? 2.1 : .95;
            // Reflect the local frame on odd turns so the roof ridge and the
            // entrance keep their orientation with respect to the footprint.
            AffineTransform saved = g.getTransform();
            g.translate(x,y);
            if ((turn & 1) != 0) {
                g.scale(-1,1);
                double swap = w;
                w = h;
                h = swap;
            }
            double l = -w*PITCH, r = -h*PITCH;
            double peak = r*.5-height-(house ? 1.6 : 0);
            polygon(new Color(house ? 0xffe8ba : 0xe2b476), -w,l, 0,0, 0,-height, -w,l-height);
            polygon(new Color(house ? 0xd6ad86 : 0x9d6d49), 0,0, h,r, h,r-height, h*.5,peak, 0,-height);
            if (house) {
                double door = p.e.doorDX+.5;
                if (turn == 0) door = w-door;
                if (!p.e.enterable() || turn == 1 || turn == 2) door = -1;
                if (door >= 0) opening(-door, .55, 0, 1.5, 0x68453b);
                if (w >= 4) for (double offset : new double[]{1.2, w-1.2}) {
                    if (Math.abs(offset-door) > 1.1) opening(-offset, .49, .57, 1.45, 0x679aba);
                }
            }
            Color tile = new Color(!house ? 0xb68355 : kind.equals("MART") ? 0x438fcc : 0xe57650);
            polygon(tile.darker(), h,r-height, h-w,l+r-height, h*.5-w,l+peak, h*.5,peak);
            polygon(tile, -w,l-height, 0,-height, h*.5,peak, h*.5-w,l+peak);
            polygon(tile.darker(), -w,l-height, 0,-height, 0,.23-height, -w,l+.23-height);
            g.setTransform(saved);
        }

        private void opening(double x, double width, double base, double top, int color) {
            double left = x-width, right = x+width;
            polygon(new Color(color), left,left*PITCH-base, right,right*PITCH-base,
                    right,right*PITCH-top, left,left*PITCH-top);
        }

        private void polygon(Color color, double... xy) {
            shape.reset();
            shape.moveTo(xy[0], xy[1]);
            for (int i = 2; i < xy.length; i += 2) shape.lineTo(xy[i], xy[i+1]);
            shape.closePath();
            g.setColor(color);
            g.fill(shape);
        }
    }
}
