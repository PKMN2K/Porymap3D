package ctrmap.humaninterface.tools;

import ctrmap.humaninterface.TileEditForm;
import ctrmap.humaninterface.Selector;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.event.MouseEvent;
import javax.swing.SwingUtilities;

public class FillTool extends AbstractTool {

	/** The tile inspector holding the bytes it fills with. */
	private final TileEditForm form;

	public FillTool(ToolHost host, TileEditForm form) {
		super(host);
		this.form = form;
	}

	public byte[] actTileData = new byte[4];
	public int originX = -1;
	public int originY = -1;
	public int lastX = -1;
	public int lastY = -1;
	public boolean locked = false;
	public boolean dragging;

	@Override
	public void onToolInit() {
		host.showToolUi(form);
		form.makeTile();
		form.lockTile(true);
	}

	public void clearRectangle() {
		originX = originY = lastX = lastY = -1;
		dragging = locked = CM2DNoUpdate = false;
	}

	@Override
	public void onZoneChanged() {
		clearRectangle();
	}

	@Override
	public void onToolShutdown() {
		clearRectangle();
		Selector.unfocus(host.map());
		form.lockTile(false);
	}

	@Override
	public void fireCancel() {
		clearRectangle();
		form.makeTile();
	}

	@Override
	public void drawOverlay(Graphics g, int imgstartx, int imgstarty, double globimgdim) {
		if ((dragging || locked) && originX != -1) {
			//DRAWN, NEVER WRITTEN HERE (census H.41): the far corner is the gesture's - painting set it, so a fill
			//with no repaint between its press and its release wrote the previous gesture's rectangle
			int dX = lastX;
			int dY = lastY;
			int oX = originX;
			int oY = originY;
			int x = Math.min(oX, dX);
			int y = Math.min(oY, dY);
			int w = Math.abs(dX - oX);
			int h = Math.abs(dY - oY);
			form.setTileLabel("New tile " + x + "x" + y + " - " + (x + w) + "x" + (y + h));
			g.setColor(Color.RED);
			g.drawRect(imgstartx + (int) Math.round(x * globimgdim), imgstarty + (int) Math.round(y * globimgdim), (int) Math.round((w + 1) * globimgdim), (int) Math.round((h + 1) * globimgdim));
		} else {
			form.setTileLabel("New tile");
		}
	}
	
	@Override
	public void onTileClick(MouseEvent e) {
		if (SwingUtilities.isRightMouseButton(e)) {
			clearRectangle();
			Selector.acqCurTile(host.inspector(), host.map());
			form.lockTile(true);
		}
	}

	@Override
	public void onTileMouseDown(MouseEvent e) {
		if (SwingUtilities.isLeftMouseButton(e)) {
			locked = false;
			originX = Selector.hilightTileX;
			originY = Selector.hilightTileY;
			lastX = originX;     //a press alone is one tile, never the last gesture's corner
			lastY = originY;
			dragging = true;
			CM2DNoUpdate = true;
		}
	}

	@Override
	public void onTileMouseUp(MouseEvent e) {
		if (SwingUtilities.isLeftMouseButton(e)) {
			follow();
            if (dragging && originX >= 0 && originY >= 0 && lastX >= 0 && lastY >= 0) {
                for (int y = Math.min(originY,lastY); y <= Math.max(originY,lastY); y++) {
                    for (int x = Math.min(originX,lastX); x <= Math.max(originX,lastX); x++) {
                        ctrmap.formats.tilemap.Tilemap r = host.map().getRegionForTile(x,y);
                        if (r != null && !java.util.Arrays.equals(r.getTileData(x%40,y%40),actTileData))
                            r.setTileData(x%40,y%40,actTileData);
                    }
                }
                host.map().scaleImage(host.map().tilemapScale);
            }
            locked = true;
			dragging = false;
			CM2DNoUpdate = false;
		}
	}

	@Override
	public void onTileMouseDragged(MouseEvent e) {
		if (dragging) {
			follow();
		}
	}

	/** The far corner to the tile under the pointer, while it is over the map. */
	private void follow() {
		if (Selector.hilightTileX != -1) {
			lastX = Selector.hilightTileX;
			lastY = Selector.hilightTileY;
		}
	}

	@Override
	public boolean getSelectorEnabled() {
		return true;
	}

	@Override
	public void updateComponents() {
	}
	
	@Override
	public boolean getNaviEnabled() {
		return false;
	}
}