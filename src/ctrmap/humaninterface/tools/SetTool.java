package ctrmap.humaninterface.tools;

import java.util.Arrays;

import ctrmap.humaninterface.TileEditForm;
import ctrmap.formats.tilemap.Tilemap;
import ctrmap.humaninterface.Selector;
import java.awt.Graphics;
import java.awt.event.MouseEvent;
import javax.swing.SwingUtilities;

public class SetTool extends AbstractTool {

	/** The tile inspector holding the bytes it stamps. */
	private final TileEditForm form;

	public SetTool(ToolHost host, TileEditForm form) {
		super(host);
		this.form = form;
	}
	public byte[] actTileData = new byte[4];
	@Override
	public void onToolInit() {
		host.showToolUi(form);
		form.makeTile();
		form.lockTile(true);
	}
	
	private int lastX = -1, lastY = -1;

	@Override
	public void onTileClick(MouseEvent e) {
		if (SwingUtilities.isRightMouseButton(e)) {
			Selector.acqCurTile(host.inspector(), host.map());
			form.lockTile(true);
		} else if (SwingUtilities.isLeftMouseButton(e)) {
			strokeTo(Selector.hilightTileX, Selector.hilightTileY);
			endStroke();
		}
	}

	@Override
	public void onTileMouseDown(MouseEvent e) {
		endStroke();
		if (SwingUtilities.isLeftMouseButton(e)) {
			lastX = Selector.hilightTileX;
			lastY = Selector.hilightTileY;
		}
	}

	@Override
	public void onTileMouseUp(MouseEvent e) {
		if (SwingUtilities.isLeftMouseButton(e) && lastX >= 0) {
			strokeTo(Selector.hilightTileX, Selector.hilightTileY);
		}
		endStroke();
	}

	@Override
	public void onTileMouseDragged(MouseEvent e) {
		if (SwingUtilities.isLeftMouseButton(e)) {
			CM2DNoUpdate = true;
			strokeTo(Selector.hilightTileX, Selector.hilightTileY);
		}
	}

	// Mouse events can skip cells at low zoom. Interpolate in map coordinates
	// and refresh each affected region once, even on a long diagonal stroke.
	private void strokeTo(int x, int y) {
		if (x < 0 || y < 0) {
			endStroke();
			return;
		}
		if (lastX < 0) {
			lastX = x;
			lastY = y;
		}
		int dx = x - lastX, dy = y - lastY;
		int steps = Math.max(Math.abs(dx), Math.abs(dy));
		int changedX = -1, changedY = -1;
		for (int i = 0; i <= steps; i++) {
			double t = steps == 0 ? 0 : (double)i / steps;
			int tx = lastX + (int)Math.round(dx * t);
			int ty = lastY + (int)Math.round(dy * t);
			Tilemap region = host.map().getRegionForTile(tx, ty);
			if (region == null || Arrays.equals(region.getTileData(tx % 40, ty % 40), actTileData)) continue;
			if (changedX >= 0 && (changedX != tx / 40 || changedY != ty / 40)) {
				host.map().perfScale(host.map().tilemapScale, changedX, changedY);
			}
			region.setTileData(tx % 40, ty % 40, actTileData);
			changedX = tx / 40;
			changedY = ty / 40;
		}
		if (changedX >= 0) host.map().perfScale(host.map().tilemapScale, changedX, changedY);
		lastX = x;
		lastY = y;
	}

	private void endStroke() {
		CM2DNoUpdate = false;
		lastX = lastY = -1;
	}

	@Override
	public void onZoneChanged() {
		endStroke();
	}

	@Override
	public void onToolShutdown() {
		fireCancel();
		form.lockTile(false);
	}

	@Override
	public void fireCancel() {
		endStroke();
		Selector.unfocus(host.map());
	}

	@Override
	public void drawOverlay(Graphics g, int imgstartx, int imgstarty, double globimgdim) {}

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
