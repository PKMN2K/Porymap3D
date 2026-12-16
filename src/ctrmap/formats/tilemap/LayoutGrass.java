package ctrmap.formats.tilemap;

import ctrmap.formats.GameFiles;
import ctrmap.formats.containers.GR;
import ctrmap.formats.h3d.BchMapModel;
import ctrmap.formats.h3d.BuildingCatalog;
import ctrmap.util.LittleEndian;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import static ctrmap.formats.tilemap.PaintedGeometry.*;

/** The separate ORAS encounter grass BCH in GR 5. The floor under a tuft is ordinary grass. */
public final class LayoutGrass {
	private static final int ROWS = 5, BLOCKS = DIM / ROWS;
	private static final int VERTICES = 30, INDICES = 45;
	// Region 5 has a mesh for every five-row block, including both edges of the map.
	private static final int REGION = 5, AREA = 8;

	private LayoutGrass() {
	}

	/** Read the final movement grid so grass covered by solid prefab footprints disappears too. */
	public static byte[] build(GameFiles files, byte[] movement, int[][] heights, Map<Integer, Set<String>> texNeeds) {
		int[] counts = new int[BLOCKS];
		boolean[] grass = new boolean[DIM * DIM];
		int total = 0;
		for (int tile = 0; tile < grass.length; tile++) {
			int offset = 4 + 4 * tile;
			boolean match = true;
			for (int k = 0; k < 4; k++) {
				match &= (movement[offset + k] & 255) == TilePalette.TALL_GRASS.tuple[k];
			}
			if (match) {
				grass[tile] = true;
				counts[tile / (ROWS * DIM)]++;
				total++;
			}
		}
		if (total == 0) {
			return new byte[128]; // Retail's empty GR 5.
		}

		byte[] raw;
		try {
			GR gr = BuildingCatalog.pristineRegion(files, REGION);
			raw = gr == null ? null : gr.getFile(5);
		} catch (Exception e) {
			throw new IllegalStateException("Cannot read the original ORAS tall grass model.", e);
		}
		if (!BchMapModel.isMapModel(raw)) {
			throw new IllegalStateException("The original ORAS tall grass model is missing from the workspace snapshot.");
		}
		BchMapModel model = new BchMapModel(raw);
		Map<Integer, BchMapModel.MeshEdit> edits = new LinkedHashMap<>();
		boolean[] seen = new boolean[BLOCKS];
		for (BchMapModel.MeshGeom mesh : model.geometry()) {
			int i = mesh.meshIndex;
			int mat = model.getMeshMaterialIndex(i);
			String name = model.getMaterialName(mat);
			BchMapModel.MeshAttr color = model.findAttr(i, 3);
			if (name == null || !name.matches("blc[0-7]0") || !model.getMaterialTextureNames(mat).contains("enc_grass")
					|| !mesh.posOk || mesh.vertexCount < VERTICES || color == null || color.type != 3 || color.elems != 4) {
				throw new IllegalStateException("Unrecognized ORAS grass mesh " + i + ".");
			}
			int block = name.charAt(3) - '0';
			if (seen[block]) {
				throw new IllegalStateException("Duplicate grass block " + name + ".");
			}
			seen[block] = true;
			int count = counts[block];
			if (count == 0) {
				// Preserve the material slot with a single zero-area triangle.
				edits.put(i, new BchMapModel.MeshEdit(Arrays.copyOfRange(raw, mesh.vtxAbs, mesh.vtxAbs + mesh.stride),
						new int[]{0, 0, 0}));
				continue;
			}
			int[] template = model.getTriangles(i);
			if (template.length < INDICES) {
				throw new IllegalStateException("Incomplete grass mesh " + name + ".");
			}
			for (int k = 0; k < INDICES; k++) {
				if (template[k] < 0 || template[k] >= VERTICES) {
					throw new IllegalStateException("Unrecognized grass triangles in " + name + ".");
				}
			}
			// Vertex 22 marks the centre in XZ. Vertex 1 sits on the floor.
			int pos = mesh.vtxAbs + mesh.posOffset;
			float x0 = LittleEndian.f32(raw, pos + 22 * mesh.stride);
			float y0 = LittleEndian.f32(raw, pos + mesh.stride + 4);
			float z0 = LittleEndian.f32(raw, pos + 22 * mesh.stride + 8);
			byte[] vertices = new byte[count * VERTICES * mesh.stride];
			int[] indices = new int[count * INDICES];
			int n = 0;
			for (int y = block * ROWS; y < (block + 1) * ROWS; y++) {
				for (int x = 0; x < DIM; x++) {
					if (!grass[y * DIM + x]) {
						continue;
					}
					float dx = ORIGIN + TILE * (x + 0.5f) - x0;
					float dy = heights[y][x] * STEP - y0;
					float dz = ORIGIN + TILE * (y + 0.5f) - z0;
					int base = n * VERTICES * mesh.stride;
					int slot = 1 + (y % ROWS) * (DIM / 4) + x / 4;
					System.arraycopy(raw, mesh.vtxAbs, vertices, base, VERTICES * mesh.stride);
					for (int v = 0; v < VERTICES; v++) {
						int p = base + v * mesh.stride;
						int xyz = p + mesh.posOffset;
						LittleEndian.putF32(vertices, xyz, LittleEndian.f32(vertices, xyz) + dx);
						LittleEndian.putF32(vertices, xyz + 4, LittleEndian.f32(vertices, xyz + 4) + dy);
						LittleEndian.putF32(vertices, xyz + 8, LittleEndian.f32(vertices, xyz + 8) + dz);
						// The native shader addresses a tile with one of four channels and
						// a 1-based slot in its block. Keep the donor's fractional weights.
						for (int k = 0; k < 4; k++) {
							int c = p + color.offset + k * 4;
							float value = LittleEndian.f32(vertices, c);
							float weight = Math.max(0.00001f, value - (int) value);
							LittleEndian.putF32(vertices, c, k == x % 4 ? slot + weight : weight);
						}
					}
					for (int k = 0; k < INDICES; k++) {
						indices[n * INDICES + k] = template[k] + n * VERTICES;
					}
					n++;
				}
			}
			edits.put(i, new BchMapModel.MeshEdit(vertices, indices));
		}
		if (edits.size() != BLOCKS) {
			throw new IllegalStateException("Incomplete ORAS grass model.");
		}
		byte[] result = model.setMeshGeometries(edits);
		BchMapModel compiled = new BchMapModel(result);
		if (!compiled.validate().isEmpty()) {
			throw new IllegalStateException("Tall grass failed validation. " + compiled.validate().get(0));
		}
		if (texNeeds != null) {
			texNeeds.computeIfAbsent(AREA, k -> new LinkedHashSet<>()).add("enc_grass");
		}
		return result;
	}
}
