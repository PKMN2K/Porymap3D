# Porymap3D

[![Build Windows x64](https://github.com/PKMN2K/Porymap3D/actions/workflows/porymap3d.yml/badge.svg)](https://github.com/PKMN2K/Porymap3D/actions/workflows/porymap3d.yml)

A Porymap-inspired desktop map editor for **Pokémon Omega Ruby and Alpha Sapphire**, forked from [CTRMap-F5](https://github.com/hdent1232/CTRMap-F5). Browse zones, paint movement tiles, and switch to the 3D terrain tools from the same window.

**[Windows builds](https://github.com/PKMN2K/Porymap3D/actions/workflows/porymap3d.yml)** · [Getting started](PORYMAP3D.md) · [Movement palette](docs/ORAS-PALETTE.md)

Open a successful run and choose **Porymap3D-Windows-x64** under Artifacts. Extract the entire ZIP and run **Porymap3D.exe**. A GitHub login is required for Actions downloads. Java is included.

![Porymap3D editing the original Brookbend practice map](docs/Porymap3D.png)

## Phase 1

The first launch opens an original practice map without a game. Three practice layouts let you try the searchable sidebar, tile brush, rectangle tool, sampling, grid, zoom, save and undo. These layouts are separate from game data.

**Open game** starts the setup wizard for your own extracted RomFS. Always work on a copy. Packing and applying terrain can change archives in that folder. **Movement tiles** change how a cell behaves. **Terrain** changes the 3D map and requires **Apply to zone**. Practice files cannot be deployed to a game.

The focus is ORAS. This build inherits limited X/Y viewing and geometry support. Generation 7 is unsupported. Automated tests use synthetic data. Retail gameplay still needs independent validation.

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
