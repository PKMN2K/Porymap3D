# Porymap3D

[![Build Windows x64](https://github.com/PKMN2K/Porymap3D/actions/workflows/porymap3d.yml/badge.svg)](https://github.com/PKMN2K/Porymap3D/actions/workflows/porymap3d.yml)

A Porymap-inspired desktop map editor for **Pokémon Omega Ruby and Alpha Sapphire**, forked from [CTRMap-F5](https://github.com/hdent1232/CTRMap-F5). Paint a top-down layout, preview the textured 3D model and compile it into a region of your game.

**[Windows builds](https://github.com/PKMN2K/Porymap3D/actions/workflows/porymap3d.yml)** · [Getting started](PORYMAP3D.md) · [Movement palette](docs/ORAS-PALETTE.md)

Open a successful run and choose **Porymap3D-Windows-x64** under Artifacts. Extract the entire ZIP and run **Porymap3D.exe**. A GitHub login is required for Actions downloads. Java is included.

![Porymap3D editing the original Brookbend practice map](docs/Porymap3D.png)

## New Map and local event scripts · 0.4

Use **Open game → Import game** with a decrypted ORAS image, ZIP or first split ZIP part, or open a working copy of an extracted RomFS. In a supported Omega Ruby project, select a map and choose **New Map**. Start with blank ground or copy a layout. Connect an entrance, add events, assign dialogue or branching commands and deploy the matching game patch.

The editor reads and verifies your executable before building the patch. Added maps have their own local script and text bank. The first added map is 536. The next three slots are editable spares. See the [map creation guide](PORYMAP3D.md#add-a-map-to-omega-ruby) for limits, testing and updating an existing project.

## Animation Studio · 0.3

Open an extracted ORAS trainer bank, pose individual joints, create keyframes, import actions from Blender and preview them on an interactive skeleton. Save editable samples as `.p3a` or compile native GF1 skeletal motion to a new LayeredFS mod. The editor verifies each repacked archive and leaves the source alone. Blender is optional for keyframing and required to import `.blend` projects.

See the [trainer animation guide](PORYMAP3D.md#create-a-trainer-animation) for male player slots, model-space feet, retiming and mod installation. Inserting a clip into an unused slot does not create an event to trigger it. This release targets ORAS trainer motion. It leaves meshes, material tracks, props and event timing unchanged.

## Map designer · 0.2

Choose **Design map** in the header, then **New** for a blank 40 × 40 region or **Example** to explore River terrace. Paint terrain and heights, place objects and save the layout as a `.p3l` file. A rotatable sketch works without a game. Open a working copy of a retail ORAS RomFS and select a zone to enable **Preview game model** and **Compile to zone**.

**Compile to zone replaces the entire target region**, including its props and extra layers. It packs the workspace into the working copy. The designer uses the game's own models and textures. Check entrances, NPCs, events, terrain edges and encounters before playing. The [guide](PORYMAP3D.md) explains how to test a mod and which data is retained.

## Movement and partial terrain editing

The first launch opens an original practice map without a game. Three practice layouts let you try the searchable sidebar, tile brush, rectangle tool, sampling, grid, zoom, save and undo. These layouts are separate from game data.

**Open game** starts the setup wizard for your own game image or extracted RomFS. Always work on a copy. Packing and applying terrain can change archives in that folder. **Movement tiles** change how a cell behaves. **Terrain** changes the 3D map and requires **Apply to zone**. Use **Copy practice map** to start a full design from practice movement tiles. Review the translation before compiling.

The focus is ORAS. This build inherits limited X/Y viewing and geometry support. Generation 7 is unsupported. CI uses synthetic data. An optional retail integration test compiles, packs and reopens a disposable copy of your extracted game. Test gameplay for each map and game version separately.

## Build from source

Use Python 3.10 or later and a JDK 17 installation with javac, java and jpackage on PATH. Dependencies are in lib. From the project root run

```sh
python tools/build-porymap.py --test
```

The tests require a desktop. On Linux a virtual display works with `xvfb-run -a -s "-screen 0 1600x1000x24" python3 tools/build-porymap.py --test`.

Start the editor with `run.bat` on Windows or `sh run.sh` on Linux or macOS. Append `--practice` to open practice mode without using a configured workspace.

To package a self-contained Windows application on Windows x64, choose an output folder without a prior Porymap3D build and run

```powershell
python tools/package-porymap.py --native dist
```

The [workflow](.github/workflows/porymap3d.yml) builds and launches the Windows package before uploading it. The fork uses its own build scripts. Historical upstream build scripts and testing notes describe the original editor.

## Lineage

This project extends CTRMap-F5 at f7116f2. Thanks to HelloOO7, hdent1232, the pk3DS researchers and the original contributors. [Porymap](https://github.com/huderlem/porymap) inspired the workflow. See [the upstream notes](docs/UPSTREAM-README.md), [license](LICENSE) and [component notices](tools/porymap-licenses/). FlatLaf 3.6.2 includes its Apache 2.0 license in the JAR. No game files are included.
