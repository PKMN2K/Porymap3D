# Porymap3D 0.1 · ORAS map editor

Porymap3D is a Porymap-inspired desktop fork of CTRMap-F5. It edits an extracted copy of Pokémon Omega Ruby or Alpha Sapphire. The map list, movement palette, symbols and three practice maps are new in this fork. The 3D renderer, archive writers and terrain tools come from CTRMap-F5. This is an early build. No game files are included.

## Start on Windows

Extract the entire Porymap3D folder. Keep the app and runtime folders beside Porymap3D.exe. Double-click the executable. The 64-bit Windows package includes Java. OpenGL 2 is needed for 3D views. You can use the 2D view without 3D acceleration.

## Try the controls without a game

1. The first launch opens Brookbend. Choose Open Field in the left list for a blank map.
2. Choose Tall grass on the right. Click or drag on the map to paint. Select Rectangle and drag from corner to corner to fill an area. Right-click with Brush or Rectangle to sample a tile. Each drag is one undo step.
3. Press Ctrl+Z to undo and Ctrl+Y to redo. Use the mouse wheel to zoom and Fit to see the whole map. Toggle Grid for cell boundaries or turn off Symbols to see flat movement colors.
4. Use Save practice or Ctrl+S. Reopen the map to see your work. Practice files live in Porymap3D/Practice under your user folder. Reset map restores the example. Save again to replace your saved layout.

Practice maps contain only movement data. They have no game models, events, textures or playable export. After setting up a game you can launch Porymap3D.exe with the --practice argument to return here.

## Edit an ORAS map

1. Back up your extracted game. Use a separate working copy. File > Pack Workspace writes archives back into the selected RomFS. Some terrain operations also repack archives. Keep your original dump separate.
2. Choose Open game or Ctrl+O. Select the extracted RomFS folder containing the a directory, then choose an empty workspace outside it. If you use pk3DS, close it before working on that copy and avoid editing the same archives in both at once.
3. Press Ctrl+F. Search by name or exact zone number, such as #5. Click a result or press Enter. If several zones share a map, make it independent before making changes meant for one zone.
4. Use Inspect, Brush or Rectangle for movement rules. Changing a movement tile does not change the 3D ground. The top-down symbols are a legend. A tree symbol marks a blocked tile and does not place a tree model. Check Tile data for the raw bytes. The included ORAS palette describes 19 common combinations. Unknown values may have approximate colors.
5. For visual work, use Terrain. Choose a brush or Buildings & decor. Review the preview with F3 and return to 2D with F2. Choose Apply to zone to commit the terrain preview. Ctrl+S alone does not apply terrain.
6. Save workspace with Ctrl+S. File > Deploy to emulator (mod) opens the deployment options. Test on a copy of your save, especially entrances, map edges, collision and encounters.

## Scope

The first target is ORAS. X/Y support inherited from CTRMap-F5 is limited to viewing and geometry. Generation 7 is unsupported. The Terrain painter works on one 40 × 40 region at a time. Appended zones beyond the original 536 have a known field-script limitation. Use existing zones for scripted content. A real ORAS game and emulator are still needed to verify gameplay.

## Credits and source

Modified on 2026-12-13 for Porymap3D, based on hdent1232/CTRMap-F5 at f7116f2, derived from HelloOO7's CTRMap. The upstream project references pk3DS research by Kaphotics and contributors. Porymap is the interface inspiration. This fork does not bundle pk3DS, Porymap or a game. The upstream self-updater is disabled.

Source and build instructions are at https://github.com/PKMN2K/Porymap3D . The editor is distributed under GPLv3. See LICENSE, docs/COMPONENTS.txt in the Windows package and the accompanying notices for FlatLaf 3.6.2, JOGL and GlueGen. FlatLaf is distributed under Apache 2.0.
