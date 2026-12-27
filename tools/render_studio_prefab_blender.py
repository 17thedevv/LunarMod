"""Render an extracted Unity prefab mesh and its resolved diffuse slot in Blender."""

import json
import sys
from pathlib import Path

import bpy
from mathutils import Vector


def render(directory):
    binding = json.loads((directory / "binding.json").read_text(encoding="utf-8"))
    bpy.ops.wm.read_factory_settings(use_empty=True)
    bpy.ops.wm.obj_import(filepath=str(directory / "mesh.obj"), forward_axis="NEGATIVE_Z", up_axis="Y")
    mesh, = [item for item in bpy.context.scene.objects if item.type == "MESH"]
    if not mesh.data.uv_layers:
        raise RuntimeError("Unity mesh export has no UV coordinates")

    material = bpy.data.materials.new(binding["materialName"])
    material.use_nodes = True
    tree = material.node_tree
    tree.nodes.clear()
    uv = tree.nodes.new("ShaderNodeTexCoord")
    mapping = tree.nodes.new("ShaderNodeMapping")
    mapping.inputs["Scale"].default_value = (*binding["uvScale"], 1)
    mapping.inputs["Location"].default_value = (*binding["uvOffset"], 0)
    image = tree.nodes.new("ShaderNodeTexImage")
    image.image = bpy.data.images.load(str(directory / "diffuse.png"))
    emission = tree.nodes.new("ShaderNodeEmission")
    output = tree.nodes.new("ShaderNodeOutputMaterial")
    tree.links.new(uv.outputs["UV"], mapping.inputs["Vector"])
    tree.links.new(mapping.outputs["Vector"], image.inputs["Vector"])
    tree.links.new(image.outputs["Color"], emission.inputs["Color"])
    tree.links.new(emission.outputs["Emission"], output.inputs["Surface"])
    mesh.data.materials.clear()
    mesh.data.materials.append(material)

    points = [mesh.matrix_world @ Vector(corner) for corner in mesh.bound_box]
    center = sum(points, Vector()) / len(points)
    radius = max((point - center).length for point in points)
    bpy.ops.object.camera_add(location=center + radius * Vector((2, -4, 1)))
    camera = bpy.context.object
    camera.rotation_euler = (center - camera.location).to_track_quat("-Z", "Y").to_euler()
    camera.data.type = "ORTHO"
    camera.data.ortho_scale = radius * 2.15
    scene = bpy.context.scene
    scene.camera = camera
    scene.world = bpy.data.worlds.new("Backdrop")
    scene.world.color = (0.025, 0.025, 0.025)
    scene.render.engine = "CYCLES"
    scene.render.threads_mode = "FIXED"
    scene.render.threads = 1
    scene.cycles.samples = 8
    scene.cycles.seed = 0
    scene.render.resolution_x = 512
    scene.render.resolution_y = 512
    scene.render.resolution_percentage = 100
    scene.view_settings.view_transform = "Standard"
    scene.render.image_settings.file_format = "PNG"
    scene.render.filepath = str(directory / "render.png")
    bpy.ops.render.render(write_still=True)


if __name__ == "__main__":
    for argument in sys.argv[sys.argv.index("--") + 1:]:
        render(Path(argument).resolve())
