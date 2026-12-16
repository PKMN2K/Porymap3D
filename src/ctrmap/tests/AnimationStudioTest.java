package ctrmap.tests;

import ctrmap.formats.animation.GfMotion;
import ctrmap.formats.animation.MotionData;
import ctrmap.formats.animation.MotionPack;
import ctrmap.formats.animation.PoseKeys;
import ctrmap.formats.containers.ContainerBytes;
import static ctrmap.util.LittleEndian.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;

/** Headless synthetic GF1, MM, BS, action I/O and pose editing regression tests. */
public final class AnimationStudioTest {
	private static int checks;

	public static void main(String[] args) throws Exception {
		decode();
		byte[] longer = edit();
		pack(false, longer);
		pack(true, longer);
		actions();
		System.out.println("Animation studio passed " + checks + " checks.");
		System.out.println("ALL PASS");
	}

	// Origin, Arm (+90 about Z), Tip (also +90 about local X).
	// The two names end exactly on a word boundary. A separate terminator
	// occupies the next word before the absolute bind quaternions.
	private static byte[] rig() {
		ByteBuffer b = ByteBuffer.allocate(104).order(ByteOrder.LITTLE_ENDIAN);
		b.put(new byte[]{3, 0, 0, 0, 2, 1, (byte) 0x89, 1});
		b.put("Arm\0Tip\0".getBytes(StandardCharsets.US_ASCII));
		b.position(20);
		float h = (float) Math.sqrt(.5);
		for (float v : new float[]{0, 0, 0, 0, 0, 0, 1,
				1, 2, 3, 0, 0, h, h,
				4, 5, 6, .5f, .5f, .5f, .5f}) {
			b.putFloat(v);
		}
		return b.array();
	}

	// Independently packed 3-bit codes. Root T has Hermite X, linear Y
	// and fixed Z. Root R uses the three angle codes. All else inherits.
	private static byte[] motion() {
		ByteBuffer b = ByteBuffer.allocate(48).order(ByteOrder.LITTLE_ENDIAN);
		b.putShort((short) 15).putShort((short) 4);
		b.put(new byte[]{(byte) 0xc0, 0x5d, (byte) 0x8d, 0x49, (byte) 0x92, 4});
		b.put(new byte[]{0, 1, 2}); // X has endpoints, Y also has a key at 2
		b.position(16);
		b.putFloat(0).putFloat(30).putFloat(0).putFloat(-30);
		b.putFloat(1).putFloat(3).putFloat(7);
		b.putFloat(-2);
		return b.array();
	}

	private static void decode() {
		byte[] data = motion();
		GfMotion.Clip c = GfMotion.read(rig(), data);
		GfMotion.Skeleton s = c.skeleton;
		check(Arrays.equals(s.names, new String[]{"Origin", "Arm", "Tip"}), "joint names");
		check(Arrays.equals(s.parents, new int[]{-1, 0, 1}) && s.flags[2] == 0x89, "hierarchy and IK flags");
		near(s.rest[1][5], Math.PI / 2, "arm rest");
		near(s.rest[2][3], Math.PI / 2, "relative tip X");
		near(s.rest[2][5], 0, "relative tip Z");
		check(c.frames == 5 && !c.present[2][6] && c.present[0][6], "endpoint and inheritance");
		check(Arrays.equals(s.rest[2], c.tracks.get("Tip")[4]), "inherited transform");
		float[][] origin = c.tracks.get("Origin");
		near(origin[2][0], 1, "unit scale");
		near(origin[0][3], Math.PI / 2, "half pi");
		near(origin[0][4], Math.PI, "pi");
		near(origin[0][5], -Math.PI / 2, "negative half pi");
		near(origin[2][6], 1, "Hermite with slopes per second");
		near(origin[1][7], 2, "linear before interior key");
		near(origin[3][7], 5, "linear after interior key");
		near(origin[4][8], -2, "constant float");
		check(Arrays.equals(data, GfMotion.replace(rig(), data, c.tracks)), "identity edit is byte exact");

		byte[] parent = rig(), terminator = rig(), keys = motion(), nan = motion();
		parent[5] = 2;
		terminator[16] = 1;
		keys[12] = 4;
		putF32(nan, 16, Float.NaN);
		reject(() -> GfMotion.skeleton(parent), "cyclic skeleton");
		reject(() -> GfMotion.skeleton(terminator), "invalid name terminator");
		reject(() -> GfMotion.skeleton(Arrays.copyOf(rig(), 103)), "short bind pose");
		reject(() -> GfMotion.read(rig(), keys), "interior key at endpoint");
		reject(() -> GfMotion.read(rig(), nan), "NaN curve");
		reject(() -> GfMotion.read(rig(), Arrays.copyOf(data, 47)), "short curve");
		reject(() -> GfMotion.read(rig(), Arrays.copyOf(data, 52)), "unexpected suffix");
	}

	private static byte[] edit() {
		GfMotion.Clip c = GfMotion.read(rig(), motion());
		float[][] tip = c.tracks.get("Tip");
		tip[1][7] = 8;
		byte[] data = GfMotion.replace(rig(), motion(), Collections.singletonMap("Tip", tip));
		GfMotion.Clip updated = GfMotion.read(rig(), data);
		check(Arrays.deepEquals(updated.tracks.get("Tip"), tip), "edit one inherited axis");
		check(Arrays.deepEquals(updated.tracks.get("Origin"), c.tracks.get("Origin")), "original samples");
		check((data[4] & 0xc0) == 0xc0 && (data[5] & 1) == 1, "retained original Hermite code");
		check(updated.present[2][6] && !updated.present[2][3], "materialized whole translation only");

		byte[] longer = null;
		for (int frames : new int[]{2, 256, 257}) {
			float[][] pose = new float[frames][9];
			for (int i = 0; i < frames; i++) {
				pose[i] = c.skeleton.rest[1].clone();
				pose[i][3] = .25f * i;
			}
			longer = GfMotion.replace(rig(), motion(), Collections.singletonMap("Arm", pose));
			GfMotion.Clip out = GfMotion.read(rig(), longer);
			check(out.frames == frames && Arrays.deepEquals(pose, out.tracks.get("Arm")), "baked duration " + frames);
			near(out.tracks.get("Origin")[frames - 1][7], 7, "omitted joint keeps final key");
			// Check the actual bytes independently. A reader and writer with
			// the same off-by-one error can still round-trip their own data.
			int keyTable = 4 + 3 * ((u16(longer, 0) + 7) / 8);
			if (frames == 256) {
				check((longer[keyTable] & 255) == 254 && longer[keyTable + 1] == 1, "one-byte key indices");
			} else if (frames == 257) {
				int aligned = (keyTable + 1) & ~1;
				check(u16(longer, aligned) == 255 && u16(longer, aligned + 2) == 1, "aligned two-byte key indices");
				near(out.tracks.get("Origin")[128][6], 1, "retimed Hermite midpoint");
			}
		}
		reject(() -> GfMotion.replace(rig(), motion(), Collections.singletonMap("Tail", tip)), "unmapped joint");
		reject(() -> GfMotion.replace(rig(), motion(), Collections.singletonMap("Tip", new float[1][9])), "single sample");
		tip[0][0] = Float.POSITIVE_INFINITY;
		reject(() -> GfMotion.replace(rig(), motion(), c.tracks), "infinite edit");
		return longer;
	}

	// A sparse five-slot bank with holes at 2 and 4. Unrelated subfiles
	// contain distinct patterns to catch incorrect relocations.
	private static byte[] container(boolean battle) {
		ByteBuffer b = ByteBuffer.allocate(640).order(ByteOrder.LITTLE_ENDIAN);
		b.put((battle ? "BS" : "MM").getBytes(StandardCharsets.US_ASCII));
		b.putShort((short) 3).putInt(128).putInt(battle ? 384 : 256).putInt(512).putInt(640);
		int start = battle ? 128 : 256;
		Arrays.fill(b.array(), battle ? 384 : 128, battle ? 512 : 256, (byte) 11);
		Arrays.fill(b.array(), 512, 640, (byte) 77);
		b.position(start);
		b.putInt(5).putInt(28).putInt(132).putInt(0).putInt(180).putInt(0).putInt(228);
		b.put(rig()).put(motion()).put(motion());
		return b.array();
	}

	private static void pack(boolean battle, byte[] longer) {
		byte[] data = container(battle);
		MotionPack original = new MotionPack(data, battle);
		check(original.count == 5 && !original.used(2) && original.samples(3) == 5, "sparse directory");
		for (int slot : new int[]{1, 2, 4}) {
			byte[] updated = original.insert(slot, longer);
			original.verify(updated, slot, longer);
			MotionPack rebuilt = new MotionPack(updated, battle);
			check(rebuilt.samples(slot) == 257 && rebuilt.samples(3) == 5, "relocated bank at " + slot);
			check(updated.length % 128 == 0 && updated.length > data.length, "outer alignment and growth");
			check(Arrays.equals(ContainerBytes.subfile(data, 2), ContainerBytes.subfile(updated, 2)), "preserve last subfile");
			if (slot == 1) {
				check(Arrays.equals(data, rebuilt.insert(slot, motion())), "shrinking reverses expansion");
			}
		}
		check(Arrays.equals(data, container(battle)), "original bytes untouched");
		reject(() -> original.data(2), "reading a hole");
		reject(() -> original.insert(0, longer), "overwriting skeleton");
		reject(() -> original.insert(5, longer), "appending outside directory");
		reject(() -> new MotionPack(data, !battle), "wrong container");
		byte[] duplicate = data.clone();
		putI32(duplicate, (battle ? 128 : 256) + 12, 132);
		reject(() -> new MotionPack(duplicate, battle), "duplicate offset");
	}

	private static void actions() throws IOException {
		MotionData base = new MotionData("Test \u00e9", 30, GfMotion.read(rig(), motion()).tracks);
		PoseKeys keys = new PoseKeys(base);
		float[] delta = {90, 0, 0, 0, 0, 2};
		keys.put("Arm", 2, delta);
		delta[0] = -20;
		near(keys.offset("Arm", 2)[0], 90, "pose key owns its values");
		near(keys.offset("Arm", 1)[0], 45, "offset interpolates in");
		near(keys.offset("Arm", 3)[0], 45, "offset interpolates out");
		MotionData posed = keys.bake();
		near(posed.tracks.get("Arm")[2][3], Math.PI / 2, "degree offset to radians");
		near(posed.tracks.get("Arm")[2][8], 5, "translation offset");
		near(base.tracks.get("Arm")[2][8], 3, "base pose untouched");
		keys.remove("Arm", 2);
		check(keys.indices("Arm").isEmpty() && keys.bake() == base, "delete restores base");
		reject(() -> keys.put("Arm", 5, delta), "pose key outside clip");
		reject(() -> keys.put("Tail", 0, delta), "pose key on unknown joint");

		float[][] spin = new float[2][9];
		spin[0][4] = (float) Math.toRadians(170);
		spin[1][4] = -spin[0][4];
		MotionData turn = new MotionData("Spin", 15, Collections.singletonMap("Arm", spin));
		near(turn.retime(3, 30).tracks.get("Arm")[1][4], Math.PI, "shortest turn through pi");
		Path file = Scratch.file("action").toPath();
		posed.write(file);
		MotionData restored = MotionData.read(file);
		check(restored.frames == 5 && restored.name.equals(posed.name) && restored.fps == 30, "action header");
		for (String joint : posed.tracks.keySet()) {
			check(Arrays.deepEquals(posed.tracks.get(joint), restored.tracks.get(joint)), "action samples for " + joint);
		}
		String header = "P3A\t1\t2\t30\tClip\n";
		String first = "Arm\t0\t1\t1\t1\t0\t0\t0\t0\t0\t0\n";
		for (String invalid : new String[]{header + first, header + first + first, "bad header\n"}) {
			Files.write(file, invalid.getBytes(StandardCharsets.UTF_8));
			try {
				MotionData.read(file);
				throw new AssertionError("Accepted malformed action");
			} catch (IOException expected) {
				checks++;
			}
		}
	}

	private static void reject(Runnable op, String message) {
		try {
			op.run();
			throw new AssertionError("Accepted " + message);
		} catch (IllegalArgumentException expected) {
			checks++;
		}
	}

	private static void near(float actual, double expected, String message) {
		check(Math.abs(actual - expected) < 0.00001, message + " expected " + expected + " got " + actual);
	}

	private static void check(boolean result, String message) {
		if (!result) {
			throw new AssertionError(message);
		}
		checks++;
	}
}
