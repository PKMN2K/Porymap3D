package ctrmap.formats.animation;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Runs the bundled action exporter in an isolated, background Blender process. */
public final class BlenderBridge {
    private BlenderBridge() {}

    public static final class Action {
        public final String armature, name;
        public final int frames;

        public Action(String armature, String name, int frames) {
            this.armature = armature;
            this.name = name;
            this.frames = frames;
        }

        @Override public String toString() {
            // Some imported actions already end in the frame count.
            String suffix = " (" + frames + ")";
            String title = name.endsWith(suffix) ? name.substring(0, name.length() - suffix.length()).trim() : name;
            return (title.isEmpty() ? name : title) + "  ·  " + frames + " frames  ·  " + armature;
        }
    }

    public static List<Action> list(Path blender, Path blend) throws IOException {
        return run(blender, blend, null, null, file -> {
            List<Action> actions = new ArrayList<>();
            try (BufferedReader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                for (String line; (line = in.readLine()) != null;) {
                    String[] fields = line.split("\t", -1);
                    if (fields.length != 3 || fields[0].isEmpty() || fields[1].isEmpty())
                        throw new IOException("Invalid action listing from Blender.");
                    int frames;
                    try {
                        frames = Integer.parseInt(fields[2]);
                    } catch (NumberFormatException ex) {
                        throw new IOException("Invalid Blender frame count.", ex);
                    }
                    if (frames < 2 || frames > MotionData.MAX_FRAMES)
                        throw new IOException("Unsupported action duration for " + fields[1]);
                    actions.add(new Action(fields[0], fields[1], frames));
                }
            }
            if (actions.isEmpty()) throw new IOException("No compatible trainer actions found.");
            return actions;
        });
    }

    public static MotionData bake(Path blender, Path blend, Action action) throws IOException {
        return bakeAction(blender, blend, action, null);
    }

    /** The target skeleton's IK flags are authoritative when available. */
    public static MotionData bake(Path blender, Path blend, Action action, boolean worldFeet) throws IOException {
        return bakeAction(blender, blend, action, worldFeet);
    }

    private static MotionData bakeAction(Path blender, Path blend, Action action, Boolean worldFeet) throws IOException {
        if (action == null || action.name == null || action.armature == null)
            throw new IOException("Select a Blender action first.");
        return run(blender, blend, action, worldFeet, file -> {
            MotionData data = MotionData.read(file);
            if (!action.name.equals(data.name) || action.frames != data.frames)
                throw new IOException("The action changed. Reload the Blender file and select it again.");
            return data;
        });
    }

    private interface Reader<T> {
        T read(Path file) throws IOException;
    }

    private static <T> T run(Path blender, Path blend, Action action, Boolean worldFeet, Reader<T> reader) throws IOException {
        if (blender == null || !Files.isRegularFile(blender) || !Files.isExecutable(blender))
            throw new IOException("Choose the Blender executable (version 4.3 or newer).");
        if (blend == null || !Files.isRegularFile(blend) || !Files.isReadable(blend))
            throw new IOException("Choose a readable Blender project.");
        Path dir = Files.createTempDirectory("porymap3d-blender-").toAbsolutePath();
        Path script = dir.resolve("porymap_animation.py");
        Path output = dir.resolve(action == null ? "actions.tsv" : "action.p3a");
        Path log = dir.resolve("blender.log");
        try {
            try (InputStream in = BlenderBridge.class.getResourceAsStream("/ctrmap/resources/porymap_animation.py")) {
                if (in == null) throw new IOException("Missing bundled Blender exporter. Rebuild or reinstall Porymap3D.");
                Files.copy(in, script);
            }
            List<String> args = new ArrayList<>(Arrays.asList(
                blender.toAbsolutePath().toString(), "--background", "--factory-startup", "--disable-autoexec",
                blend.toAbsolutePath().toString(), "--python-exit-code", "1", "--python", script.toString(),
                "--", action == null ? "--list" : "--export", output.toString()));
            if (action != null) {
                args.add("--armature=" + action.armature);
                args.add("--action=" + action.name);
                if (worldFeet != null) args.add(worldFeet ? "--feet=world" : "--feet=local");
            }
            // Redirect both streams directly to disk. Driver warnings can fill a pipe
            // before Blender has even finished loading the file.
            Process process = new ProcessBuilder(args).directory(dir.toFile())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
            try {
                if (!process.waitFor(3, TimeUnit.MINUTES)) {
                    process.destroyForcibly().waitFor(5, TimeUnit.SECONDS);
                    throw new IOException("Blender timed out after 3 minutes.");
                }
            } catch (InterruptedException ex) {
                process.destroyForcibly();
                Thread.currentThread().interrupt();
                throw new IOException("Blender export interrupted.", ex);
            }
            if (process.exitValue() != 0 || !Files.isRegularFile(output))
                throw new IOException("Blender could not export the action. " + diagnostic(log));
            return reader.read(output);
        } finally {
            // A cancelled exporter may leave a partial temporary output.
            try (DirectoryStream<Path> files = Files.newDirectoryStream(dir)) {
                for (Path file : files) Files.deleteIfExists(file);
            }
            Files.deleteIfExists(dir);
        }
    }

    private static String diagnostic(Path log) throws IOException {
        String last = "";
        try (BufferedReader in = new BufferedReader(new InputStreamReader(Files.newInputStream(log), StandardCharsets.UTF_8))) {
            for (String line; (line = in.readLine()) != null;) {
                if (line.startsWith("P3A ERROR: ")) return line.substring(11);
                if (!line.trim().isEmpty() && !line.startsWith("Blender ") && !line.startsWith("Read blend:"))
                    last = line.trim();
            }
        }
        return last.isEmpty() ? "Check the Blender version and project file." : last;
    }
}
