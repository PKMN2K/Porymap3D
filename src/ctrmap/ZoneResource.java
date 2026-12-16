package ctrmap;

import ctrmap.gamedef.ArchiveType;
import static ctrmap.util.LittleEndian.i32;
import static ctrmap.util.LittleEndian.u16;
import static ctrmap.util.LittleEndian.putU16;

/**
 * Shared header fields and their byte offsets. Map, area and story text are archive indices.
 * The original script tag is retained for compatibility with existing projects. Local event
 * scripts live inside each zone container, independently of these four fields.
 */
public enum ZoneResource {

	/** Atmosphere, water animations, prop registry and NPC models. Forked by {@link AreaForker}. */
	AREA("area", 0x02, ArchiveType.AREA_DATA),
	/** The map: the matrix and every FieldData region under it. Forked by {@link GeometryForker}. */
	MAP("map", 0x04, ArchiveType.MAP_MATRIX),
	/** The zone's story text file. */
	TEXT("story text", 0x06, ArchiveType.STORYTEXT),
	/**
	 * Header tag copied from the template. The Omega Ruby patch builder uses it to select
	 * the template's Pawn native functions for an added zone. Changing the tag leaves
	 * that zone's local script and its NPCs, objects and triggers intact.
	 */
	SCRIPT("script tag", 0x18, null);

	/** What to call it in a sentence a user reads. */
	public final String label;
	/** Byte offset of its u16 id inside the zone header (ZO subfile 0). */
	public final int headerOffset;
	/** The archive its id indexes, or null for a tag without an archive. */
	public final ArchiveType archive;

	ZoneResource(String label, int headerOffset, ArchiveType archive) {
		this.label = label;
		this.headerOffset = headerOffset;
		this.archive = archive;
	}

	/** Whether this resource has a separately copyable archive entry. */
	public boolean forkable() {
		return archive != null;
	}

	/** This resource's id, read out of a whole ZO container's bytes. */
	public int idIn(byte[] zoBytes) {
		return u16(zoBytes, i32(zoBytes, 4) + headerOffset);
	}

	/** Points a ZO container's header at a different id of this resource, in place. */
	public void setIn(byte[] zoBytes, int id) {
		putU16(zoBytes, i32(zoBytes, 4) + headerOffset, id);
	}

	/** This resource's id in a row of the master zone-header table. */
	public int idInMasterRow(byte[] master, int zoneIndex) {
		return u16(master, zoneIndex * GeometryForker.MASTER_ROW + headerOffset);
	}
}
