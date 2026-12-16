package ctrmap.formats.animation;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Gen VI GF1 trainer skeletal animation. The inputs are the raw skeleton
 * (entry zero) and one motion from the same GF1 pack, without archive headers.
 * Sample rows contain scale XYZ, Euler XYZ in radians and translation XYZ.
 * Transforms are parent-relative except for the animated positions of IK
 * targets (bone flag 8), which are in model space.
 */
public final class GfMotion {
	/** Bounds the size of expanded clips in the editor. */
	public static final int MAX_FRAMES = 4096;
	private static final float[] CONSTANTS = {0, 0, (float) (Math.PI / 2), (float) Math.PI, (float) (-Math.PI / 2)};
	private static final int[] SRT = {6, 7, 8, 3, 4, 5, 0, 1, 2}; // GF1 stores T,R,S
	private static final float EPSILON = 0.00002f; // suppress matrix decomposition noise

	private GfMotion() {
	}

	public static final class Skeleton {
		public final String[] names;
		public final int[] parents, flags;
		/** Local rest transforms in sample row order. */
		public final float[][] rest;

		private Skeleton(int count) {
			names = new String[count];
			parents = new int[count];
			flags = new int[count];
			rest = new float[count][9];
		}
	}

	public static final class Clip {
		public final Skeleton skeleton;
		/** Number of samples, including both endpoints. */
		public final int frames;
		/** All joints, including unkeyed ones. Indexed by name, frame, channel. */
		public final Map<String, float[][]> tracks = new LinkedHashMap<>();
		/** False for a channel inherited from the skeleton. */
		public final boolean[][] present;

		private Clip(Skeleton skeleton, Motion motion) {
			this.skeleton = skeleton;
			frames = motion.end + 1;
			present = new boolean[skeleton.names.length][9];
			for (int i = 0; i < skeleton.names.length; i++) {
				float[][] rows = new float[frames][9];
				tracks.put(skeleton.names[i], rows);
				for (int j = 0; j < 9; j++) {
					int axis = SRT[j];
					Curve curve = motion.curves[9 * i + j];
					present[i][axis] = curve != null;
					for (int f = 0; f < frames; f++) {
						rows[f][axis] = curve == null ? skeleton.rest[i][axis] : curve.at(f);
					}
				}
			}
		}
	}

	public static Skeleton skeleton(byte[] raw) {
		ByteBuffer in = buffer(raw);
		try {
			int count = in.get() & 255;
			check(count > 0, "Empty skeleton");
			in.get(); // number of auxiliary IK records after the bind transforms
			Skeleton s = new Skeleton(count);
			s.parents[0] = -1;
			s.names[0] = "Origin";
			for (int i = 1; i < count; i++) {
				s.parents[i] = in.get() & 255;
				check(s.parents[i] < i, "Invalid parent at joint " + i);
				s.flags[i] = in.get() & 255;
				in.get(); // subtree size
			}
			Set<String> names = new HashSet<>();
			names.add(s.names[0]);
			for (int i = 1; i < count; i++) {
				int start = in.position();
				while (in.get() != 0) {
					// Names are stored consecutively, with no name for Origin.
				}
				String name = new String(raw, start, in.position() - start - 1, StandardCharsets.UTF_8);
				check(!name.isEmpty() && name.indexOf('\uFFFD') < 0 && names.add(name), "Invalid or duplicate joint name at " + i);
				s.names[i] = name;
			}
			// The string table ends in a second NUL, even when the final
			// joint name and its own terminator already fill a four-byte word.
			check(in.get() == 0, "Invalid GF1 joint table terminator");
			align(in, 4);
			double[][] world = new double[count][4];
			double[] identity = {0, 0, 0, 1};
			for (int i = 0; i < count; i++) {
				float[] rest = s.rest[i];
				Arrays.fill(rest, 0, 3, 1f);
				for (int j = 6; j < 9; j++) {
					rest[j] = finite(in.getFloat());
				}
				for (int j = 0; j < 4; j++) {
					world[i][j] = finite(in.getFloat());
				}
				localEuler(i == 0 ? identity : world[s.parents[i]], world[i], rest);
			}
			return s;
		} catch (BufferUnderflowException ex) {
			throw new IllegalArgumentException("Truncated GF1 skeleton", ex);
		}
	}

	// Bind rotations are absolute quaternions. Convert conjugate(parent) * joint
	// to the same local XYZ convention used by animation channels.
	private static void localEuler(double[] p, double[] q, float[] out) {
		double x = p[3]*q[0] - p[0]*q[3] - p[1]*q[2] + p[2]*q[1];
		double y = p[3]*q[1] - p[1]*q[3] - p[2]*q[0] + p[0]*q[2];
		double z = p[3]*q[2] - p[2]*q[3] - p[0]*q[1] + p[1]*q[0];
		double w = p[3]*q[3] + p[0]*q[0] + p[1]*q[1] + p[2]*q[2];
		double n = w*w + x*x + y*y + z*z;
		check(n > 1e-12, "Invalid bind quaternion");
		double sinY = 2*(w*y - z*x) / n;
		if (Math.abs(sinY) >= 1 - 1e-12) {
			out[3] = (float) (2 * Math.atan2(x, w));
			out[4] = (float) Math.copySign(Math.PI / 2, sinY);
			out[5] = 0;
		} else {
			out[3] = (float) Math.atan2(2*(w*x + y*z), n - 2*(x*x + y*y));
			out[4] = (float) Math.asin(sinY);
			out[5] = (float) Math.atan2(2*(w*z + x*y), n - 2*(y*y + z*z));
		}
	}

	public static Clip read(byte[] skeleton, byte[] motion) {
		Skeleton s = skeleton(skeleton);
		return new Clip(s, decode(motion, s.names.length));
	}

	/**
	 * Replace named tracks. At unchanged duration untouched curves keep their
	 * original interpolation and keys. On a duration change omitted joints
	 * are sampled across the original time span. Both endpoints are included.
	 */
	public static byte[] replace(byte[] skeleton, byte[] motion, Map<String, float[][]> tracks) {
		Skeleton s = skeleton(skeleton);
		Motion m = decode(motion, s.names.length);
		check(tracks != null && !tracks.isEmpty(), "No replacement tracks");
		Set<String> names = new HashSet<>(Arrays.asList(s.names));
		int frames = 0;
		for (Map.Entry<String, float[][]> entry : tracks.entrySet()) {
			check(names.contains(entry.getKey()), "Unknown GF1 joint " + entry.getKey());
			float[][] rows = entry.getValue();
			check(rows != null && rows.length >= 2 && rows.length <= MAX_FRAMES, "Expected 2 to " + MAX_FRAMES + " samples");
			check(frames == 0 || frames == rows.length, "Inconsistent track durations");
			frames = rows.length;
			for (float[] row : rows) {
				check(row != null && row.length == 9, "Expected nine SRT values per sample");
				for (float value : row) {
					finite(value);
				}
			}
		}
		boolean retime = m.end != frames - 1;
		boolean changed = retime;
		for (int i = 0; i < s.names.length; i++) {
			float[][] rows = tracks.get(s.names[i]);
			if (rows == null && !retime) {
				continue;
			}
			for (int base = i * 9; base < i * 9 + 9; base += 3) {
				boolean skipped = m.curves[base] == null;
				// A single GF1 code covers a whole inherited XYZ vector.
				// If one axis changes the other two must be written as well.
				if (skipped && (rows == null || matchesRest(rows, SRT[base % 9], s.rest[i]))) {
					continue;
				}
				for (int j = base; j < base + 3; j++) {
					Curve old = m.curves[j];
					if (rows == null && old.keys == null) {
						continue;
					}
					int axis = SRT[j % 9];
					float[] samples = new float[frames];
					boolean same = old != null && (!retime || old.keys == null);
					for (int f = 0; f < frames; f++) {
						samples[f] = rows == null ? old.at((double) f * m.end / (frames - 1)) : rows[f][axis];
						if (same && Math.abs(samples[f] - old.at(f)) > EPSILON) {
							same = false;
						}
					}
					if (!same) {
						m.curves[j] = baked(samples);
						changed = true;
					}
				}
			}
		}
		return changed ? encode(m, frames - 1) : motion.clone();
	}

	private static boolean matchesRest(float[][] rows, int first, float[] rest) {
		for (float[] row : rows) {
			for (int a = first; a < first + 3; a++) {
				if (Math.abs(row[a] - rest[a]) > EPSILON) {
					return false;
				}
			}
		}
		return true;
	}

	private static Curve baked(float[] samples) {
		for (float sample : samples) {
			if (Math.abs(sample - samples[0]) > EPSILON) {
				Curve c = new Curve(6); // linear, one key per sampled frame
				c.values = samples;
				c.keys = new int[samples.length];
				for (int k = 0; k < c.keys.length; k++) {
					c.keys[k] = k;
				}
				return c;
			}
		}
		Curve constant = new Curve(samples[0] == 0 ? 0 : 5);
		constant.values = new float[]{samples[0]};
		return constant;
	}

	private static final class Curve {
		final int kind;
		int[] keys;
		float[] values, slopes;

		Curve(int kind) {
			this.kind = kind;
		}

		float at(double frame) {
			if (keys == null) {
				return values[0];
			}
			int i = Arrays.binarySearch(keys, (int) frame);
			if (i < 0) {
				i = -i - 2;
			}
			if (keys[i] == frame || i == keys.length - 1) {
				return values[i];
			}
			double length = keys[i + 1] - keys[i];
			double t = (frame - keys[i]) / length;
			double left = values[i], right = values[i + 1];
			if (slopes == null) {
				return (float) (left + (right - left) * t);
			}
			// Hermite tangents are in units per second at 30 frames per second.
			double delta = t*t * (3 - 2*t) * (right - left);
			double tangent = t*(1 - t) * ((1 - t)*slopes[i] - t*slopes[i + 1]) * length / 30;
			return finite((float) (left + delta + tangent));
		}
	}

	private static final class Motion {
		final int end;
		final Curve[] curves; // null marks all three axes of an inherited vector
		int prefix;

		Motion(int end, int joints) {
			this.end = end;
			curves = new Curve[9 * joints];
		}
	}

	private static Motion decode(byte[] raw, int joints) {
		ByteBuffer in = buffer(raw);
		try {
			int count = in.getShort() & 65535;
			int end = in.getShort() & 65535;
			check(end >= 1 && end < MAX_FRAMES, "Unsupported GF1 duration " + (end + 1));
			check(count >= 2 + 3 * joints && count <= 2 + 9 * joints, "Invalid GF1 channel count");
			Motion m = new Motion(end, joints);
			// Eight three-bit codes per 24-bit word, least significant first.
			int word = 0, index = 0;
			for (int i = 0; i < count; i++) {
				if (i % 8 == 0) {
					word = (in.getShort() & 65535) | ((in.get() & 255) << 16);
				}
				int kind = word & 7;
				word >>>= 3;
				if (i < 2) {
					check(kind < 6, "Unsupported GF1 prefix");
					m.prefix |= kind << (3 * i);
					continue;
				}
				check(index < m.curves.length, "Extra GF1 channels");
				if (kind == 1) {
					check(index % 3 == 0, "Misaligned inherited GF1 vector");
					index += 3;
				} else {
					m.curves[index++] = new Curve(kind);
				}
			}
			check(index == m.curves.length, "GF1 motion does not match the skeleton");

			boolean wide = end > 255;
			if (wide) {
				align(in, 2);
			}
			for (Curve c : m.curves) {
				if (c != null && c.kind >= 6) {
					int interior = index(in, wide);
					check(interior < end, "Too many GF1 keys");
					c.keys = new int[interior + 2];
					c.keys[interior + 1] = end;
					for (int k = 1; k <= interior; k++) {
						c.keys[k] = index(in, wide);
						check(c.keys[k] > c.keys[k - 1] && c.keys[k] < end, "Invalid GF1 key order");
					}
				}
			}
			align(in, 4);
			for (Curve c : m.curves) {
				if (c == null) {
					continue;
				}
				if (c.kind < 5) {
					c.values = new float[]{CONSTANTS[c.kind]};
					continue;
				}
				c.values = new float[c.keys == null ? 1 : c.keys.length];
				if (c.kind == 7) {
					c.slopes = new float[c.values.length];
				}
				for (int k = 0; k < c.values.length; k++) {
					c.values[k] = finite(in.getFloat());
					if (c.slopes != null) {
						c.slopes[k] = finite(in.getFloat());
					}
				}
			}
			check(!in.hasRemaining(), "Unexpected data after GF1 curves");
			return m;
		} catch (BufferUnderflowException ex) {
			throw new IllegalArgumentException("Truncated GF1 motion", ex);
		}
	}

	private static byte[] encode(Motion m, int end) {
		int[] kinds = new int[2 + m.curves.length];
		kinds[0] = m.prefix & 7;
		kinds[1] = m.prefix >> 3;
		int count = 2, indices = 0, floats = 0;
		for (int j = 0; j < m.curves.length; j++) {
			Curve c = m.curves[j];
			if (c == null) {
				kinds[count++] = 1;
				j += 2;
				continue;
			}
			kinds[count++] = c.kind;
			if (c.keys != null) {
				indices += c.keys.length - 1; // count, then all interior frame numbers
			}
			if (c.kind >= 5) {
				floats += c.values.length * (c.slopes == null ? 1 : 2);
			}
		}
		boolean wide = end > 255;
		int header = 4 + 3 * ((count + 7) / 8);
		int tableEnd = wide ? ((header + 1) & ~1) + 2 * indices : header + indices;
		ByteBuffer out = ByteBuffer.allocate(((tableEnd + 3) & ~3) + 4 * floats).order(ByteOrder.LITTLE_ENDIAN);
		out.putShort((short) count).putShort((short) end);
		for (int i = 0; i < count; i += 8) {
			int word = 0;
			for (int k = 0; k < 8 && i + k < count; k++) {
				word |= kinds[i + k] << (3 * k);
			}
			out.putShort((short) word).put((byte) (word >>> 16));
		}
		if (wide) {
			align(out, 2);
		}
		for (Curve c : m.curves) {
			if (c != null && c.keys != null) {
				putIndex(out, wide, c.keys.length - 2);
				for (int k = 1; k < c.keys.length - 1; k++) {
					putIndex(out, wide, c.keys[k]);
				}
			}
		}
		align(out, 4);
		for (Curve c : m.curves) {
			if (c != null && c.kind >= 5) {
				for (int k = 0; k < c.values.length; k++) {
					out.putFloat(c.values[k]);
					if (c.slopes != null) {
						out.putFloat(c.slopes[k]);
					}
				}
			}
		}
		return out.array();
	}

	private static ByteBuffer buffer(byte[] raw) {
		check(raw != null, "Missing GF1 data");
		return ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
	}

	private static void align(ByteBuffer b, int boundary) {
		int position = (b.position() + boundary - 1) & -boundary;
		check(position <= b.limit(), "Truncated GF1 padding");
		b.position(position);
	}

	private static int index(ByteBuffer in, boolean wide) {
		return wide ? in.getShort() & 65535 : in.get() & 255;
	}

	private static void putIndex(ByteBuffer out, boolean wide, int value) {
		if (wide) {
			out.putShort((short) value);
		} else {
			out.put((byte) value);
		}
	}

	private static float finite(float value) {
		check(Float.isFinite(value), "Non-finite GF1 value");
		return value;
	}

	private static void check(boolean valid, String message) {
		if (!valid) {
			throw new IllegalArgumentException(message);
		}
	}
}
