"""Bake ORAS trainer actions to Porymap3D's sampled .p3a interchange format.

Install as a Blender add-on and choose File > Export with a trainer armature
and its action active, or run in background mode with one of these arguments
after --python porymap_animation.py -- :

    --list actions.tsv
    --export clip.p3a --action "My walk" [--armature "Field rig"] [--feet world|local]

Input rigs use the game's joint names and rest axes, with Y-up converted to
Blender Z-up. Animate the pose bones, including Origin for root motion. Mesh
visibility, face textures, prop actions and scene placement are outside .p3a.
For standalone export from a renamed rig, set the Boolean armature object
property p3a_world_feet if the custom skeleton uses model-space foot targets.
"""

bl_info = {
    "name": "Porymap3D trainer action",
    "author": "Porymap3D",
    "version": (1, 0, 0),
    "blender": (4, 3, 0),
    "location": "File > Export",
    "description": "Bake the active ORAS trainer action to a Porymap3D .p3a file",
    "category": "Import-Export",
}

import argparse
from contextlib import contextmanager
import math
import os
from pathlib import Path
import re
import sys
import tempfile

import bpy
from bpy_extras.io_utils import ExportHelper
from mathutils import Matrix


BONE_PATH = re.compile(r'^pose\.bones\["((?:\\.|[^"\\])*)"\]')
TO_GAME = Matrix.Rotation(-math.pi / 2, 4, 'X')
FEET = {"LFoot", "RFoot"}
# ORAS a/0/2/1 entries whose foot channels use flag 0x89. Most field
# trainers, including contest and cycling forms, use local translations.
WORLD_FOOT_ENTRIES = {
    110, 111, 118, 170, 171, 172, 357, 358, 359, 361, 362, 364, 369, 370,
    424, 425, 426, 438, 478, 517, 521, 523, 524, 525, 526, 529, 530, 540,
}


def valid_name(name):
    if not name.strip() or len(name) > 255 or re.search(r"[\x00-\x1f\x7f]", name):
        raise ValueError(f"Invalid action, armature or joint name {name!r}")
    return name


@contextmanager
def output_file(filename):
    path = Path(filename).absolute()
    if bpy.data.filepath and path.resolve() == Path(bpy.data.filepath).resolve():
        raise ValueError("Choose an output other than the source Blender file.")
    tmp = tempfile.NamedTemporaryFile(mode="w", dir=path.parent, encoding="utf-8",
                                      newline="\n", delete=False)
    try:
        with tmp:
            yield tmp
        os.replace(tmp.name, path)
    finally:
        Path(tmp.name).unlink(missing_ok=True)


def frame_range(action):
    start, end = action.frame_range
    frames = range(math.floor(start), math.ceil(end) + 1)
    if not 2 <= len(frames) <= 4096:
        raise ValueError(f"Action {action.name!r} needs 2–4096 frames, got {len(frames)}.")
    return frames


def trainer(rig):
    return (rig and rig.type == 'ARMATURE' and rig.users_scene
            and {"Origin", "Waist", *FEET}.issubset(rig.data.bones.keys()))


def joints(rig):
    # The wrapper, visibility switches and separate equipment roots are not
    # joints in the motion file. Preserve the armature's native joint order.
    root = rig.data.bones["Origin"]
    native = {root.name, *(bone.name for bone in root.children_recursive)}
    if not 1 <= len(native) <= 256 or not FEET.issubset(native):
        raise ValueError("Expected an ORAS trainer hierarchy under Origin.")
    return [valid_name(b.name) for b in rig.data.bones if b.name in native]


def action_bones(action):
    # Blender 4.4+ stores curves in layered actions. Slot handles identify
    # individual targets when one action animates multiple objects.
    if getattr(action, "layers", None):
        groups = ((bag.slot_handle, bag.fcurves) for layer in action.layers
                  for strip in layer.strips for bag in strip.channelbags)
    else:
        groups = [(None, getattr(action, "fcurves", ()))]
    result = {}
    for handle, curves in groups:
        for curve in curves:
            match = BONE_PATH.match(curve.data_path)
            if match and not curve.mute:
                result.setdefault(handle, set()).add(bpy.utils.unescape_identifier(match[1]))
    return result


def candidates(action, rigs):
    keyed = action_bones(action)
    preferred = action.get("Rig")
    if preferred and bpy.data.objects.get(preferred) is not None:
        rigs = [rig for rig in rigs if rig.name == preferred]
    matches = []
    for rig in rigs:
        names = set(rig.data.bones.keys())
        slots = [slot for slot, bones in keyed.items() if bones <= names]
        if not slots:
            continue
        anim = rig.animation_data
        current = anim and anim.action == action
        active = getattr(anim, "action_slot_handle", None) if current else None
        if len(slots) > 1 and active not in slots:
            raise ValueError(f"Select the action slot for {action.name!r} on {rig.name!r}.")
        matches.append((rig, active if active in slots else slots[0]))
    # A file may also have comparison rigs with the same rest skeleton.
    for predicate in (lambda r: r.animation_data and r.animation_data.action == action,
                      lambda r: r == bpy.context.active_object,
                      lambda r: bpy.context.scene in r.users_scene):
        preferred = [pair for pair in matches if predicate(pair[0])]
        if preferred:
            return preferred
    return matches


def list_actions(filename, rigs):
    rows = []
    for action in bpy.data.actions:
        try:
            count = len(frame_range(action))
            for rig, _ in candidates(action, rigs):
                rows.append(f"{valid_name(rig.name)}\t{valid_name(action.name)}\t{count}\n")
        except ValueError as error:
            print(f"Skipping {action.name!r}: {error}", file=sys.stderr)
    if not rows:
        raise ValueError("No compatible ORAS trainer actions found.")
    with output_file(filename) as out:
        out.writelines(rows)


@contextmanager
def isolated_action(rig, action, slot, scene):
    # Sample the actual rig so constraints and drivers point at the intended
    # objects. Restore the user's timeline, NLA settings and unkeyed pose.
    existing = rig.animation_data
    anim = rig.animation_data_create()
    if anim.use_tweak_mode:
        raise ValueError("Exit NLA tweak mode before exporting an action.")
    previous = anim.action
    old_slot = getattr(anim, "action_slot", None)
    settings = (anim.use_nla, anim.action_blend_type, anim.action_influence)
    position = rig.data.pose_position
    frame = scene.frame_current, scene.frame_subframe
    # Restoring via matrix_basis would normalize unkeyed quaternions and
    # discard the user's Euler winding. Preserve the raw channels instead.
    original_pose = [(bone, tuple(bone.location), tuple(bone.scale),
                      tuple(bone.rotation_quaternion), tuple(bone.rotation_euler),
                      tuple(bone.rotation_axis_angle)) for bone in rig.pose.bones]
    try:
        rig.data.pose_position = 'POSE'
        anim.use_nla, anim.action_blend_type, anim.action_influence = False, 'REPLACE', 1.0
        anim.action = action
        if slot is not None:
            anim.action_slot_handle = slot
        # Switching actions otherwise leaves unkeyed bones in the old pose.
        for bone in rig.pose.bones:
            bone.matrix_basis = Matrix.Identity(4)
        rig.update_tag()
        yield
    finally:
        if existing:
            anim.action = previous
            if old_slot is not None:
                anim.action_slot = old_slot
            anim.use_nla, anim.action_blend_type, anim.action_influence = settings
        else:
            rig.animation_data_clear()
        rig.data.pose_position = position
        for bone, loc, scale, quat, euler, axis in original_pose:
            bone.location, bone.scale = loc, scale
            bone.rotation_quaternion, bone.rotation_euler, bone.rotation_axis_angle = quat, euler, axis
        rig.update_tag()
        scene.frame_set(frame[0], subframe=frame[1])


def components(bone, angles, world_feet, units):
    if bone.name == "Origin":
        matrix = TO_GAME @ bone.matrix
    else:
        try:
            matrix = bone.parent.matrix.inverted() @ bone.matrix
        except ValueError as error:
            raise ValueError(f"Singular parent transform for {bone.name}.") from error
    translation, rotation, scale = matrix.decompose()
    if any(abs(v) > 0.001 for row in Matrix.LocRotScale(translation, rotation, scale) - matrix
           for v in row):
        raise ValueError(f"Cannot represent shear on {bone.name}.")
    # GF1 field trainers use model-space IK targets for foot translations.
    # Their rotations, like all GF2 battle channels, remain parent-local.
    if world_feet and bone.name in FEET:
        translation = (TO_GAME @ bone.matrix).translation
    if bone.name in angles:
        euler = rotation.to_euler('XYZ', angles[bone.name])
    else:
        euler = rotation.to_euler('XYZ')
    angles[bone.name] = euler
    values = (*scale, *euler, *(translation / units))
    if not all(math.isfinite(v) and abs(v) <= 100000 for v in values):
        raise ValueError(f"Invalid transform on {bone.name}.")
    return "\t".join(format(v, ".9g") for v in values)


def uses_world_feet(rig):
    if "p3a_world_feet" in rig:
        return bool(rig["p3a_world_feet"])
    root = rig.data.bones["Origin"].parent
    skeleton = rig.get("Skeleton source", root.name if root else "")
    if skeleton.startswith("rsbt"):
        return False
    return (rig.get("Entry") in WORLD_FOOT_ENTRIES
            or skeleton in {"rstr0001_00_fi", "rstr0002_00_fi"})


def export_action(filename, rig, action, slot, feet=None):
    names = joints(rig)
    frames = frame_range(action)
    valid_name(action.name)
    world_feet = uses_world_feet(rig) if feet is None else feet == "world"
    units = float(rig.get("oras_scale", rig.get("ORAS scale", 1.0)))
    if units <= 0 or not math.isfinite(units):
        raise ValueError("The armature's ORAS scale must be positive.")
    scene = bpy.context.scene if bpy.context.scene in rig.users_scene else rig.users_scene[0]
    layer = next((layer for layer in scene.view_layers if rig.name in layer.objects), None)
    if layer is None:
        raise ValueError(f"Enable a view layer containing {rig.name!r}.")
    fps = scene.render.fps / scene.render.fps_base
    if not 1 <= fps <= 240:
        raise ValueError("Scene frame rate must be 1–240 fps.")
    angles = {}
    with output_file(filename) as out, bpy.context.temp_override(scene=scene, view_layer=layer):
        out.write(f"P3A\t1\t{len(frames)}\t{fps:.9g}\t{action.name}\n")
        with isolated_action(rig, action, slot, scene):
            for sample, frame in enumerate(frames):
                scene.frame_set(frame)
                evaluated = rig.evaluated_get(bpy.context.evaluated_depsgraph_get())
                for name in names:
                    values = components(evaluated.pose.bones[name], angles, world_feet, units)
                    out.write(f"{name}\t{sample}\t{values}\n")
                if out.tell() > 64 * 1024 * 1024:
                    raise ValueError("Action exceeds the 64 MiB limit. Shorten the clip.")


def main(argv):
    parser = argparse.ArgumentParser(description="Export ORAS trainer animation to Porymap3D")
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--list", metavar="FILE")
    mode.add_argument("--export", metavar="FILE")
    parser.add_argument("--action")
    parser.add_argument("--armature")
    parser.add_argument("--feet", choices=("local", "world"),
                        help="Override automatic detection using the target skeleton's IK flags")
    args = parser.parse_args(argv)
    rigs = [rig for rig in bpy.data.objects if trainer(rig)]
    if args.armature is not None:
        rigs = [rig for rig in rigs if rig.name == args.armature]
        if not rigs:
            raise ValueError(f"No ORAS trainer armature named {args.armature!r}.")
    if args.list:
        list_actions(args.list, rigs)
        return
    if not args.action:
        raise ValueError("--export requires an exact --action name.")
    action = bpy.data.actions.get(args.action)
    if action is None:
        raise ValueError(f"Action {args.action!r} not found.")
    found = candidates(action, rigs)
    if not found:
        raise ValueError(f"No matching trainer armature for action {action.name!r}.")
    if len(found) != 1:
        raise ValueError(f"Multiple matching armatures for {action.name!r}. Specify --armature.")
    rig, slot = found[0]
    export_action(args.export, rig, action, slot, args.feet)


class P3A_OT_export(bpy.types.Operator, ExportHelper):
    bl_idname = "export_anim.porymap3d"
    bl_label = "Export Porymap3D Action"
    filename_ext = ".p3a"
    filter_glob: bpy.props.StringProperty(default="*.p3a", options={'HIDDEN'})

    def execute(self, context):
        rig = context.active_object
        try:
            if not trainer(rig) or not rig.animation_data or not rig.animation_data.action:
                raise ValueError("Select an ORAS trainer armature with an active action.")
            action = rig.animation_data.action
            choices = candidates(action, [rig])
            if not choices:
                raise ValueError(f"No matching pose channels for {rig.name!r}.")
            export_action(self.filepath, rig, action, choices[0][1])
        except Exception as error:
            self.report({'ERROR'}, str(error))
            return {'CANCELLED'}
        self.report({'INFO'}, f"Exported {action.name} to {self.filepath}")
        return {'FINISHED'}


def export_menu(self, context):
    self.layout.operator(P3A_OT_export.bl_idname, text="Porymap3D Trainer Action (.p3a)")


def register():
    bpy.utils.register_class(P3A_OT_export)
    bpy.types.TOPBAR_MT_file_export.append(export_menu)


def unregister():
    bpy.types.TOPBAR_MT_file_export.remove(export_menu)
    bpy.utils.unregister_class(P3A_OT_export)


if __name__ == "__main__":
    if "--" in sys.argv:
        try:
            main(sys.argv[sys.argv.index("--") + 1:])
        except Exception as error:
            print(f"P3A ERROR: {error}", file=sys.stderr, flush=True)
            sys.exit(1)
    else:
        register()
