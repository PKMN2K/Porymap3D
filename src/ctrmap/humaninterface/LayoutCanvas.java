package ctrmap.humaninterface;

import ctrmap.MapLayout;
import ctrmap.MapPainter.Placed;
import ctrmap.formats.h3d.BuildingCatalog;
import ctrmap.formats.tilemap.TilePalette;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import static ctrmap.MapLayout.SIZE;

/** Pixel-aligned, top-down editing. A gesture, including a fast drag, is one undo step. */
final class LayoutCanvas extends JComponent {
    enum Layer { TERRAIN, HEIGHT, OBJECT }
    enum Tool { BRUSH, RECTANGLE, FILL }
    Layer layer = Layer.TERRAIN;
    Tool tool = Tool.BRUSH;
    TilePalette terrain = TilePalette.PATH;
    BuildingCatalog.Entry object;
    int elevation = 1;
    boolean showGrid, erase;
    List<LayoutTarget.Anchor> anchors = Collections.emptyList();
    private MapLayout before;
    private Point anchor, previous, cursor;
    private final ArrayDeque<MapLayout> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private int zoom;
    private final Runnable changed, sampled;
    private final Consumer<String> status;
    MapLayout layout;
    MapLayout original;
    ctrmap.ElevationEdit patch;

    private static final Color[] HEIGHTS = {
        new Color(0xdcefeb), new Color(0xa9dfca), new Color(0x80d2c3), new Color(0x80bfd1),
        new Color(0x89b0df), new Color(0xa3a3de), new Color(0xc4a3dc)
    };
    static Color levelColor(int i) { return HEIGHTS[i]; }

    boolean changedAt(int x,int y) {
        return original!=null && (original.ground[y][x]!=layout.ground[y][x]
            || original.level[y][x]!=layout.level[y][x]);
    }

    int changedTiles() {
        int n=0;
        for(int y=0;y<SIZE;y++)for(int x=0;x<SIZE;x++)if(changedAt(x,y))n++;
        return n;
    }

    private boolean editable(int x,int y) {
        if(original==null)return true;
        TilePalette was=original.ground[y][x],now=layout.ground[y][x];
        if(was==TilePalette.TALL_GRASS)return false;
        if(layer==Layer.HEIGHT)return now.floor && (now!=was || !Float.isNaN(patch.groundY(x,y)));
        return terrain!=TilePalette.TALL_GRASS && terrain!=TilePalette.VOID;
    }

    private void fillPatch(Point p) {
        ArrayDeque<Integer> queue=new ArrayDeque<>();
        boolean[][] seen=new boolean[SIZE][SIZE];
        queue.add(p.y*SIZE+p.x);
        while(!queue.isEmpty()) {
            int k=queue.removeFirst(),x=k%SIZE,y=k/SIZE;
            if(seen[y][x])continue;
            seen[y][x]=true;
            if(!editable(x,y))continue;
            if(layer==Layer.TERRAIN ? before.ground[y][x]!=before.ground[p.y][p.x]
                                   : before.level[y][x]!=before.level[p.y][p.x])continue;
            set(x,y);
            if(x>0)queue.add(k-1);
            if(y>0)queue.add(k-SIZE);
            if(x<SIZE-1)queue.add(k+1);
            if(y<SIZE-1)queue.add(k+SIZE);
        }
    }

    LayoutCanvas(MapLayout initial, Runnable changed, Runnable sampled, Consumer<String> status) {
        this.layout = initial;
        this.changed = changed;
        this.sampled = sampled;
        this.status = status;
        setName("layoutCanvas");
        setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.CROSSHAIR_CURSOR));
        MouseAdapter input = new MouseAdapter() {
            @Override public void mouseMoved(MouseEvent e) { hover(point(e)); }
            @Override public void mouseExited(MouseEvent e) { hover(null); }
            @Override public void mousePressed(MouseEvent e) {
                Point p = point(e);
                if (p==null || before!=null) return;
                if (SwingUtilities.isRightMouseButton(e)) {
                    if(original==null || (layout.ground[p.y][p.x]!=TilePalette.TALL_GRASS &&
                        layout.ground[p.y][p.x]!=TilePalette.VOID))terrain=layout.ground[p.y][p.x];
                    elevation = layout.level[p.y][p.x];
                    if (layer==Layer.OBJECT) {
                        Placed found = layout.at(p.x,p.y);
                        if (found==null) return;
                        object=found.e;
                        erase=false;
                    }
                    sampled.run();
                    return;
                }
                if (!SwingUtilities.isLeftMouseButton(e)) return;
                before = layout.copy();
                anchor=previous=p;
                if (layer==Layer.OBJECT) {
                    stamp(p);
                    finish();
                } else if (tool==Tool.FILL) {
                    if(original==null)layout.fill(p.x,p.y,layer==Layer.TERRAIN ? terrain : null,elevation);
                    else fillPatch(p);
                    finish();
                } else {
                    if (tool==Tool.BRUSH) set(p.x,p.y);
                    hover(p);
                }
            }
            @Override public void mouseDragged(MouseEvent e) {
                Point p = point(e);
                if (before==null || p==null) return;
                if (tool==Tool.BRUSH) stroke(previous,p);
                previous=p;
                hover(p);
            }
            @Override public void mouseReleased(MouseEvent e) {
                if (before==null || !SwingUtilities.isLeftMouseButton(e)) return;
                Point p = point(e);
                if (p==null) p=previous;
                if (tool==Tool.RECTANGLE) {
                    for (int y=Math.min(anchor.y,p.y);y<=Math.max(anchor.y,p.y);y++)
                        for (int x=Math.min(anchor.x,p.x);x<=Math.max(anchor.x,p.x);x++) set(x,y);
                } else stroke(previous,p);
                finish();
                if(patch!=null)hover(p);
            }
        };
        addMouseListener(input);
        addMouseMotionListener(input);
    }

    void replace(MapLayout next) {
        before=null;
        anchor=previous=null;
        layout=next;
        undo.clear();
        redo.clear();
        changed.run();
    }

    boolean canUndo() { return !undo.isEmpty(); }
    boolean canRedo() { return !redo.isEmpty(); }
    void history(boolean back) {
        if (before!=null) return;
        ArrayDeque<MapLayout> source = back ? undo : redo;
        if (source.isEmpty()) return;
        (back ? redo : undo).push(layout);
        layout=source.pop();
        changed.run();
    }

    private void finish() {
        if (!layout.same(before)) {
            undo.push(before);
            if (undo.size()>80) undo.removeLast();
            redo.clear();
        }
        before=null;
        anchor=previous=null;
        changed.run();
    }

    private void hover(Point p) {
        cursor=p;
        if (p!=null) {
            Placed item = layout.at(p.x,p.y);
            String text="X " + p.x + "    Y " + p.y + "       " + layout.ground[p.y][p.x].label
                + "    ·    Level " + layout.level[p.y][p.x];
            if(patch!=null) {
                float h=patch.groundY(p.x,p.y);
                text+="    ·    Map "+(patch.x*SIZE+p.x)+", "+(patch.y*SIZE+p.y);
                text+=Float.isNaN(h)?"    ·    No original floor":String.format(java.util.Locale.ROOT,
                    "    ·    Original height %.1f",h);
                if(!editable(p.x,p.y))text+="    ·    Protected";
            }
            if (item!=null) text+="    ·    " + item.e.name;
            for (LayoutTarget.Anchor a : anchors)
                if (a.x==p.x && a.y==p.y) text+="    ·    " + (a.warp ? "Warp #" : "NPC #") + a.id;
            status.accept(text);
        }
        repaint();
    }

    private void stamp(Point p) {
        if (erase) {
            layout.objects.remove(layout.at(p.x,p.y));
        } else if (object!=null) {
            Placed item = new Placed(object,p.x,p.y,!object.enterable());
            String why=layout.placementProblem(item);
            if (why==null) layout.objects.add(item);
            else status.accept(why);
        }
    }

    private void stroke(Point a, Point b) {
        int dx=b.x-a.x,dy=b.y-a.y,n=Math.max(Math.abs(dx),Math.abs(dy));
        for (int i=1;i<=n;i++) set(a.x+Math.round((float)dx*i/n),a.y+Math.round((float)dy*i/n));
    }

    private void set(int x, int y) {
        if (!editable(x,y))return;
        if (layer==Layer.TERRAIN) {
            layout.ground[y][x]=terrain;
            if(original!=null && (!terrain.floor || (terrain==original.ground[y][x] && Float.isNaN(patch.groundY(x,y)))))
                layout.level[y][x]=original.level[y][x];
        }
        else if (layer==Layer.HEIGHT) {
            Placed p=layout.at(x,y);
            if (p==null) layout.level[y][x]=elevation;
            else for (int v=p.ty;v<p.ty+p.e.tilesH();v++) for (int u=p.tx;u<p.tx+p.e.tilesW();u++)
                layout.level[v][u]=elevation;
        }
    }

    void zoom(int delta) {
        zoom = delta==0 ? 0 : Math.max(8,Math.min(48,unit()+delta));
        setPreferredSize(new Dimension(zoom*SIZE+16,zoom*SIZE+16));
        revalidate();
        repaint();
    }
    int unit() { return zoom==0 ? Math.max(1,(Math.min(getWidth(),getHeight())-16)/SIZE) : zoom; }
    private int left() { return (getWidth()-unit()*SIZE)/2; }
    private int top() { return (getHeight()-unit()*SIZE)/2; }
    private Point point(MouseEvent e) {
        int x=Math.floorDiv(e.getX()-left(),unit()), y=Math.floorDiv(e.getY()-top(),unit());
        return x<0 || x>=SIZE || y<0 || y>=SIZE ? null : new Point(x,y);
    }

    static Color color(TilePalette t) {
        switch (t) {
            case GRASS: return new Color(0xa3d487);
            case TALL_GRASS: return new Color(0x4d9962);
            case WATER: return new Color(0x378ec6);
            case PATH: return new Color(0xdab078);
            case SAND: return new Color(0xf2d690);
            case ROCK: return new Color(0x777782);
            case WALKWAY: return new Color(0xbc8149);
            default: return t.color();
        }
    }
    static void drawTile(Graphics g,TilePalette t,int x,int y,int d,int u,int v) {
        g.setColor(color(t));
        g.fillRect(x,y,d,d);
        int[] b=t.tuple;
        if (t==TilePalette.ROCK) {
            g.setColor(new Color(0x56586a));
            g.fillRoundRect(x+d/10,y+d/4,4*d/5,7*d/10,d/2,d/2);
            g.setColor(new Color(0xa7a5ad));
            g.fillRoundRect(x+d/10,y+d/8,7*d/10,d/2,d/3,d/3);
        } else if (t==TilePalette.PATH) {
            g.setColor(new Color(0xc19867));
            g.fillRect(x+d*(1+u%3)/5,y+d*(1+v%3)/5,Math.max(1,d/8),1);
        } else if (t==TilePalette.DOOR) {
            g.setColor(EditorDesk.INK);
            g.fillRect(x+d/4,y+d/5,d/2,4*d/5);
        } else TileSymbols.draw(g,b[0]<<24|b[1]<<16|b[2]<<8|b[3],x,y,d,u,v);
    }

    @Override protected void paintComponent(Graphics orig) {
        Graphics2D g=(Graphics2D)orig.create();
        int d=unit();
        g.translate(left(),top());
        Rectangle clip=g.getClipBounds();
        for (int y=0;y<SIZE;y++) for (int x=0;x<SIZE;x++) {
            int px=x*d,py=y*d;
            if (!clip.intersects(px,py,d,d)) continue;
            int level=layout.level[y][x];
            boolean heights=patch!=null && layer==Layer.HEIGHT;
            if (heights) {
                boolean active=editable(x,y);
                g.setColor(active ? levelColor(level) : new Color(0x7b8998));
                g.fillRect(px,py,d,d);
                if (!active) {
                    g.setColor(new Color(0x8795a5));
                    g.drawLine(px,py+d-1,px+d-1,py);
                } else if (level>0 && d>=12) {
                    g.setColor(EditorDesk.INK);
                    g.setFont(getFont().deriveFont(java.awt.Font.BOLD,(float)Math.min(14,d-4)));
                    String value=String.valueOf(level);
                    g.drawString(value,px+(d-g.getFontMetrics().stringWidth(value))/2,py+(d+g.getFontMetrics().getAscent())/2-1);
                }
            } else drawTile(g,layout.ground[y][x],px,py,d,x,y);
            if (!heights && level>0) {
                g.setColor(new Color(255,252,196,level*16));
                g.fillRect(px,py,d,d);
                g.setColor(new Color(0x704c3a));
                if (y+1<SIZE && layout.level[y+1][x]<level) g.fillRect(px,py+d-3,d,3);
                if (x+1<SIZE && layout.level[y][x+1]<level) g.fillRect(px+d-2,py,2,d);
                if (x>0 && layout.level[y][x-1]<level) g.fillRect(px,py,2,d);
                if (y>0 && layout.level[y-1][x]<level) g.fillRect(px,py,d,2);
                if (layer==Layer.HEIGHT && d>=10) {
                    g.setColor(EditorDesk.INK);
                    g.setFont(getFont().deriveFont(java.awt.Font.BOLD,(float)Math.min(15,d-1)));
                    g.drawString(String.valueOf(level),px+d/4,py+d*4/5);
                }
            }
            if(changedAt(x,y)) {
                g.setColor(new Color(0xf08032));
                g.drawRect(px,py,d-1,d-1);
            }
        }
        for (Placed p:layout.objects) drawObject(g,p,d);
        if (showGrid) {
            g.setColor(new Color(18,42,69,55));
            for (int i=0;i<=SIZE;i++) {
                g.drawLine(0,i*d,SIZE*d,i*d);
                g.drawLine(i*d,0,i*d,SIZE*d);
            }
        }
        for (LayoutTarget.Anchor a : anchors) drawAnchor(g,a,d);
        if (cursor!=null) {
            int x=cursor.x, y=cursor.y, w=1, h=1;
            boolean valid=editable(x,y);
            if (layer==Layer.OBJECT && object!=null && !erase) {
                w=object.tilesW(); h=object.tilesH();
                valid=layout.placementProblem(new Placed(object,x,y,false))==null;
            } else if (anchor!=null && tool==Tool.RECTANGLE) {
                w=Math.abs(anchor.x-x)+1; h=Math.abs(anchor.y-y)+1;
                x=Math.min(x,anchor.x); y=Math.min(y,anchor.y);
            }
            g.setColor(valid ? new Color(255,255,255,96) : new Color(230,54,54,150));
            g.fillRect(x*d,y*d,w*d,h*d);
            g.setColor(valid ? EditorDesk.INK : Color.RED);
            g.drawRect(x*d,y*d,w*d-1,h*d-1);
        }
        g.dispose();
    }

    private void drawAnchor(Graphics2D g, LayoutTarget.Anchor a, int d) {
        int s=Math.min(20,d);
        int x=a.x*d+(d-s)/2, y=a.y*d+(d-s)/2;
        g.setColor(Color.WHITE);
        if (a.warp) {
            g.fillRect(x,y,s,s);
            g.setColor(new Color(0xbb460d));
            g.fillRect(x+1,y+1,s-2,s-2);
            g.setColor(Color.WHITE);
            g.fillRect(x+s/3,y+s/4,s/3,s*3/5);
        } else {
            g.fillOval(x,y,s,s);
            g.setColor(new Color(0x6438a6));
            g.fillOval(x+1,y+1,s-2,s-2);
            g.setColor(Color.WHITE);
            g.fillOval(x+s/3,y+s/5,s/3,s/3);
            g.fillRoundRect(x+s/4,y+s*3/5,s/2,s/5,s/6,s/6);
        }
    }

    private void drawObject(Graphics2D g,Placed p,int d) {
        int x=p.tx*d, y=p.ty*d,w=p.e.tilesW()*d,h=p.e.tilesH()*d;
        String kind=p.e.kind;
        if (kind.contains("TREE") || kind.contains("BUSH")) {
            int tree=Math.min(w,h);
            g.setColor(new Color(22,61,41,93));
            g.fillOval(x+w/10,y+h*3/5,4*w/5,h*2/5);
            TileSymbols.draw(g,0x21000001,x+(w-tree)/2,y,tree,p.tx,p.ty);
        } else if (kind.contains("SIGN") || kind.contains("FENCE")) {
            g.setColor(new Color(0x6b4829)); g.fillRect(x+w/3,y,w/3,h);
            g.setColor(new Color(0xd48b4e)); g.fillRect(x,y+h/6,w,h/2);
        } else {
            g.setColor(new Color(0x6b433b)); g.fillRoundRect(x,y,w,h,6,6);
            g.setColor(new Color(0xffe2ac)); g.fillRect(x+w/12,y+h/2,5*w/6,h*2/5);
            g.setColor(new Color(kind.equals("MART") ? 0x338abd : 0xd36343));
            g.fillRoundRect(x+2,y+2,w-4,h/2,6,6);
            for (int row=1;row<=3;row++) {
                g.setColor(new Color(0xa84f3e)); g.fillRect(x+2,y+h*row/8,w-4,2);
                g.setColor(new Color(0xf3b073)); g.fillRect(x+2,y+h*row/8+2,w-4,1);
            }
            int pane=Math.max(4,d*3/4);
            for (int side:new int[]{1,4}) {
                g.setColor(new Color(0x81504a)); g.fillRect(x+w*side/6-2,y+h*5/8-2,pane+4,pane+4);
                g.setColor(new Color(0x6fbac9)); g.fillRect(x+w*side/6,y+h*5/8,pane,pane);
                g.setColor(new Color(0xfff1c0)); g.fillRect(x+w*side/6+pane/2,y+h*5/8,1,pane);
            }
            if (p.e.doorDX>=0) {
                g.setColor(EditorDesk.INK);
                g.fillRect(x+p.e.doorDX*d,y+p.e.doorDY*d,d,d);
            }
        }
    }
}
