package ctrmap.setup;

import ctrmap.WorkspaceSession;
import ctrmap.Ui;
import ctrmap.formats.codepatch.ZoneLimitPatch;
import ctrmap.gamedef.*;
import java.awt.Component;
import ctrmap.humaninterface.LoadingDialog;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.zip.*;
import javax.swing.*;

/** Reads the editor's archives from a plain cartridge dump without modifying the source.
 * ZIP names and IVFC names never determine a destination outside our archive allowlist. */
public final class OrasImport {
	private OrasImport() {}
	private static final int MB = 1024 * 1024;
	private static final long MAX = 5L * 1024 * MB;
	private static final String CODE = "ExeFS/code.bin";

	public static byte[] pickCode(Component parent, WorkspaceSession ws) throws IOException {
		File root = ws.gameDir().getAbsoluteFile().getParentFile();
		for (String name : new String[]{CODE, "exefs/code.bin", "ExeFS/.code.bin", "code.bin"}) {
			File candidate = new File(root, name);
			if (candidate.isFile()) {
				try { return readCode(candidate); } catch (IOException | IllegalStateException unrecognized) { /* prompt below */ }
			}
		}
		JFileChooser picker = new JFileChooser(root);
		picker.setDialogTitle("Choose the original Omega Ruby code.bin, game image or first ZIP part");
		if (Ui.choose(parent, picker, false) == null) return null;
		return readCode(picker.getSelectedFile());
	}

	private static byte[] readCode(File file) throws IOException {
		if (file.getName().toLowerCase(Locale.ROOT).endsWith(".bin") && file.length() <= 16L * MB) {
			byte[] b = Files.readAllBytes(file.toPath());
			ZoneLimitPatch.verify(b);
			return b;
		}
		return load(file, null, () -> false);
	}

	static File choose(Component owner) {
		JFileChooser source = new JFileChooser();
		source.setDialogTitle("Choose a decrypted ORAS image (.3ds, .cci, .cxi, .zip or .zip.001)");
		if (Ui.choose(owner, source, false) == null) return null;
		JFileChooser target = new JFileChooser(source.getCurrentDirectory());
		target.setSelectedFile(new File(source.getCurrentDirectory(), "Porymap3D Project"));
		target.setDialogTitle("Give the new project folder a name");
		if (Ui.choose(owner, target, true) == null) return null;
		File folder = target.getSelectedFile();
		AtomicBoolean cancel = new AtomicBoolean();
		LoadingDialog dialog = LoadingDialog.cancellable("Reading the game and copying the editor archives…", () -> cancel.set(true));
		File image = source.getSelectedFile();
		SwingWorker<File, Void> worker = new SwingWorker<File, Void>() {
			protected File doInBackground() throws Exception {
				importGame(image, folder.toPath(), cancel::get);
				return folder;
			}
			protected void done() { dialog.close(); }
		};
		worker.execute();
		dialog.showDialog();
		try { return worker.get(); }
		catch (Exception ex) {
			if (!cancel.get()) Ui.error(owner, ctrmap.util.Bytes.reason(ex.getCause() == null ? ex : ex.getCause()),
					"Could not import this game");
			return null;
		}
	}

	static void importGame(File image, Path folder, BooleanSupplier cancel) throws IOException {
		folder = folder.toAbsolutePath();
		if (Files.exists(folder)) throw new IOException("Choose a new project name. This folder already exists.");
		Path temp = Files.createTempDirectory(folder.getParent(), ".porymap-");
		boolean done = false;
		try {
			byte[] code = load(image, temp.resolve("RomFS"), cancel);
			DumpCheck.Result result = DumpCheck.check(temp.resolve("RomFS").toFile());
			if (!result.usable() || result.game != GameType.ORAS) throw new IOException("Expected the full ORAS game. " + result.headline);
			Files.createDirectories(temp.resolve("ExeFS"));
			Files.write(temp.resolve(CODE), code, StandardOpenOption.CREATE_NEW);
			Files.createDirectory(temp.resolve("Workspace"));
			if (cancel.getAsBoolean()) throw new InterruptedIOException("Cancelled");
			Files.move(temp, folder);
			done = true;
		} finally {
			if (!done) {
				try (java.util.stream.Stream<Path> files = Files.walk(temp)) {
					files.sorted(Comparator.reverseOrder()).forEach(f -> { try { Files.deleteIfExists(f); } catch (IOException ignore) {} });
				}
			}
		}
	}

	private static byte[] load(File image, Path dst, BooleanSupplier cancel) throws IOException {
		String name = image.getName().toLowerCase(Locale.ROOT);
		boolean zip = name.endsWith(".zip") || name.endsWith(".zip.001");
		List<InputStream> parts = new ArrayList<>();
		try {
			if (name.endsWith(".zip.001")) {
				String prefix = image.getPath().substring(0, image.getPath().length() - 3);
				for (int n = 1; n <= 128; n++) {
					File part = new File(prefix + String.format(Locale.ROOT, "%03d", n));
					if (!part.isFile()) break;
					parts.add(new FileInputStream(part));
				}
			} else parts.add(new FileInputStream(image));
			try (InputStream input = new BufferedInputStream(new SequenceInputStream(Collections.enumeration(parts)), MB)) {
				if (!zip) return new Reader(input, cancel).read(dst);
				try (ZipInputStream zin = new ZipInputStream(input)) {
					ZipEntry entry;
					while ((entry = zin.getNextEntry()) != null) {
						if (entry.isDirectory()) continue;
						if (entry.getSize() > MAX) throw new IOException("Game image is too large.");
						if (!entry.getName().toLowerCase(Locale.ROOT).matches(".*\\.(3ds|cci|cxi)"))
							throw new IOException("Choose a ZIP with the decrypted .3ds, .cci or .cxi image as its first file.");
						Reader reader = new Reader(zin, cancel);
						byte[] code = reader.read(dst);
						if (dst != null) while (reader.next(reader.buffer, 0, reader.buffer.length) != -1) {} // Check the ZIP CRC.
						return code;
					}
					throw new IOException("No game image found in this ZIP.");
				}
			}
		} catch (EOFException e) {
			throw new IOException("Incomplete image. For split ZIPs put every numbered part together and choose .zip.001.", e);
		} finally {
			for (InputStream part : parts) part.close();
		}
	}

	private static void check(boolean ok) throws IOException {
		if (!ok) throw new IOException("Unrecognized or damaged ORAS image. Use a decrypted full game dump.");
	}

	private static int word(byte[] b, int p) throws IOException {
		check(p >= 0 && p <= b.length - 4);
		return (b[p] & 255) | ((b[p + 1] & 255) << 8) | ((b[p + 2] & 255) << 16) | b[p + 3] << 24;
	}
	private static long u32(byte[] b, int p) throws IOException { return Integer.toUnsignedLong(word(b,p)); }
	private static boolean magic(byte[] b, int p, String s) { return s.equals(new String(b, p, s.length(), StandardCharsets.US_ASCII)); }

	static byte[] expand(byte[] src) throws IOException {
		int n = src.length, packed = word(src,n - 8), growth = word(src,n - 4);
		int start = n - (packed & 0xffffff), pos = n - (packed >>> 24);
		check(start >= 0 && pos > start && pos <= n - 8 && growth > 0 && growth <= 16 * MB - n);
		int dest = n + growth;
		byte[] out = Arrays.copyOf(src, dest);
		while (pos > start) {
			int flags = src[--pos] & 255;
			for (int bit = 128; bit != 0 && pos > start; bit >>= 1) {
				if ((flags & bit) == 0) {
					check(dest > start);
					out[--dest] = src[--pos];
				} else {
					check(pos - start >= 2);
					int token = (src[--pos] & 255) << 8 | (src[--pos] & 255);
					int distance = 3 + (token & 4095), length = 3 + (token >>> 12);
					check(dest + distance <= out.length && dest - length >= start);
					for (int j = 0; j < length; j++) { dest--; out[dest] = out[dest + distance]; }
				}
			}
		}
		check(dest == start);
		return out;
	}

	private static final class Reader {
		final InputStream in;
		final BooleanSupplier cancel;
		final byte[] buffer = new byte[128 * 1024];
		long position;
		final Map<Long, String> paths = new TreeMap<>();
		final Map<Long, Integer> sizes = new HashMap<>();
		final Set<String> allow = new HashSet<>();
		final Set<Integer> dirs = new HashSet<>(), files = new HashSet<>();

		Reader(InputStream stream, BooleanSupplier stop) { in = stream; cancel = stop; }
		int next(byte[] b, int off, int len) throws IOException {
			if (cancel.getAsBoolean()) throw new InterruptedIOException("Cancelled");
			int n = in.read(b, off, len);
			if (n > 0) { position += n; check(position <= MAX); }
			return n;
		}
		void transfer(long count, OutputStream dest) throws IOException {
			check(count >= 0 && count <= MAX - position);
			while (count > 0) {
				int n = next(buffer, 0, (int)Math.min(count, buffer.length));
				if (n < 0) throw new EOFException();
				if (dest != null) dest.write(buffer,0,n);
				count -= n;
			}
		}
		byte[] at(long offset, int size) throws IOException {
			check(size > 0 && size <= 16 * MB);
			transfer(offset - position, null);
			byte[] b = new byte[size];
			for (int p = 0; p < size;) {
				int n = next(b,p,size - p);
				if (n < 0) throw new EOFException();
				p += n;
			}
			return b;
		}
		byte[] read(Path dst) throws IOException {
			long n = 0;
			byte[] h = at(0,512);
			if (magic(h,256,"NCSD")) {
				n = 512 * u32(h,0x120);
				h = at(n,512);
			}
			check(magic(h,256,"NCCH") && (h[0x18f] & 4) != 0 && (h[0x18e] & 255) <= 8);
			int unit = 512 << h[0x18e];
			long exe = n + u32(h,0x1a0) * unit;
			long rom = n + u32(h,0x1b0) * unit, end = rom + u32(h,0x1b4) * unit;
			check(end <= MAX && exe < rom);
			byte[] ex = at(exe,512);
			int i = 0;
			while (i < 160 && !magic(ex,i,".code")) i += 16;
			check(i < 160);
			byte[] raw = at(exe + 512 + u32(ex,i + 8),word(ex,i + 12));
			byte[] code;
			try { ZoneLimitPatch.verify(raw); code = raw; }
			catch (IllegalStateException compressed) { code = expand(raw); }
			if (dst == null) { ZoneLimitPatch.verify(code); return code; }
			byte[] ivfc = at(rom,0x60);
			int shift = word(ivfc,0x4c);
			check(magic(ivfc,0,"IVFC") && shift >= 5 && shift <= 20);
			long mask = (1L << shift) - 1;
			long level = rom + ((0x60 + u32(ivfc,8) + mask) & ~mask);
			byte[] root = at(level,40);
			check(word(root,0) == 40);
			byte[] d = at(level + u32(root,12),word(root,16));
			byte[] f = at(level + u32(root,28),word(root,32));
			long base = level + u32(root,36);
			check(base >= position && base < end);
			GameProfile profile = GameProfile.of(GameType.ORAS);
			for (ArchiveType t : ArchiveType.values()) {
				String path = profile.archivePath(t);
				if (path != null) allow.add(path.startsWith("/") ? path.substring(1) : path);
			}
			Collections.addAll(allow,profile.detectFile(),"a/1/3/3","a/3/0/0");
			scan(d, f, 0, "", 0);
			long total = 0;
			for (Map.Entry<Long, String> entry : paths.entrySet()) {
				int count = sizes.get(entry.getKey());
				long start = base + entry.getKey();
				total += count;
				check(total <= 1024L * MB && start + count <= end);
				transfer(start - position, null);
				Path file = dst.resolve(entry.getValue());
				Files.createDirectories(file.getParent());
				try (OutputStream output = Files.newOutputStream(file,StandardOpenOption.CREATE_NEW)) {
					transfer(count,output);
				}
			}
			transfer(end - position,null);
			return code;
		}
		String name(byte[] b, int p, boolean root) throws IOException {
			int len = word(b,p - 4);
			check(len >= 0 && len <= 512 && (len & 1) == 0 && p <= b.length - len && (len == 0) == root);
			String s = new String(b,p,len,StandardCharsets.UTF_16LE);
			check(!s.contains("/") && !s.contains("\\") && !s.equals("..") && !s.equals(".") && s.indexOf(0) < 0);
			return s;
		}
		void scan(byte[] d, byte[] f, int id, String prefix, int depth) throws IOException {
			check(depth <= 16);
			for (; id != -1; id = word(d,id + 4)) {
				check(id >= 0 && id <= d.length - 24 && dirs.add(id) && dirs.size() < 65536);
				String dir = name(d,id + 24,depth == 0);
				String path = prefix + (dir.isEmpty() ? "" : dir + "/");
				for (int i = word(d,id + 12); i != -1; i = word(f,i + 4)) {
					check(i >= 0 && i <= f.length - 32 && files.add(i) && files.size() < 65536 && word(f,i) == id);
					String file = path + name(f,i + 32,false);
					if (!allow.contains(file)) continue;
					check(word(f,i + 12) == 0 && word(f,i + 20) == 0 && word(f,i + 16) > 0);
					long offset = u32(f,i + 8);
					check(paths.put(offset,file) == null);
					sizes.put(offset,word(f,i + 16));
				}
				scan(d,f,word(d,id + 8),path,depth + 1);
			}
		}
	}
}
