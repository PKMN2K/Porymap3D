# Porymap3D 0.4 · ORAS maps, events and trainer animations

Porymap3D is a Porymap-inspired desktop fork of CTRMap-F5. It edits an extracted copy of Pokémon Omega Ruby or Alpha Sapphire. The map list, movement palette, symbols and three practice maps are new in this fork. The 3D renderer, archive writers and terrain tools come from CTRMap-F5. This is an early build. No game files are included.

## Start on Windows

Extract the entire Porymap3D folder. Keep the app and runtime folders beside Porymap3D.exe. Double-click the executable. The 64-bit Windows package includes Java. OpenGL 2 is needed for 3D views. You can use the 2D view without 3D acceleration.

## Add a map to Omega Ruby

1. Extract the Windows archive. Open **Porymap3D.exe → Open game** and advance to the game folder step. Choose **Import game**. Select a decrypted cartridge image (`.3ds`, `.cci`, `.cxi`) or a ZIP whose first file is that image. For a split ZIP keep every part together and select `.zip.001`. Give the project a new folder name.
2. The importer copies the archives the editor needs, extracts the executable to `ExeFS/code.bin` and prepares a separate workspace. Keep the original game to play with the mod. If you already have a working copy of RomFS you can browse to it instead. The wizard can ask for your original decompressed executable or image when adding a map.
3. Open a map from the list. Press **New Map** above the map. Enter a location name and choose **Blank canvas** or **Copy the template layout**. Each blank region is 40 × 40 tiles. A copy can keep the original NPCs, props, triggers, warps and local event scripts. Blank maps start with flat ground and no events. New encounter lists start empty.
4. For an entrance, check **Connect**. Create a new warp on free ground or reuse a doorway. The review shows the two endpoints. Reusing a warp replaces its destination and can cut off access to the room it used to lead to. New exterior doors block a single tile. Leave the tile immediately south walkable and approach by moving north. A door event alone does not place a visible building. Add a landmark when painting the map.
5. Choose **Review → Create and pack**. Packing writes pending edits into the working copy and updates `code.ips` in the workspace. There is no undo across a pack. The new map opens automatically. Use **Added maps** to find all new slots or search by number, for example `#536`.
6. Use **Design map** to paint terrain, **Elevation** for local heights and **Properties** for map settings. Adjust NPCs, props and upper layers after changing the ground below them. Check the 3D preview. Where edited tiles have no exact material match, the editor infers the surface from their movement rules.
7. Choose **Events** and select a tile. Use **New** to place a person, object, trigger or warp. Select the event and choose **Commands**, or use **Event scripts** on the map toolbar. Add **Show text**, or build a conditional sequence with flags, variables, items or trainer battles. Click **Compile & assign** to give that event its own local script case. The old case remains available. Use **Script source** for unsupported retail logic.
8. Save, then choose **File → Deploy to emulator (mod)**. The matching workspace patch is preselected for expanded projects. Install both the changed RomFS archives and `exefs/code.ips` for the same game version. Fully restart the emulator. Test with a disposable save. For a project from an earlier version use **Make zone-limit patch** to regenerate the patch from its original executable. The older layout-only patch cannot run the new scripts reliably.

### What remains shared

Local code is stored inside each zone. The header's script tag helps the patch builder select compatible engine functions. Two maps can share a case number or header tag and execute different commands. Global flags, variables, trainer records and destinations still belong to the same game. Use distinct flag IDs for independent story progress. Changing global data can affect other maps.

The game expects the zone table to end at a multiple of four. Starting at 536, **New Map** creates map 536 and blank, editable maps 537–539. The next batch starts at 540. Each batch uses four area IDs. A clean retail project has room for six complete batches with this workflow, less if you have made other private areas. Use the spare maps before allocating more. Other format limits, including free location names and memory for each script and its text, also apply.

### Verification and compatibility

The executable patch was tested with Omega Ruby USA Rev 2 in Azahar. The editor checks the executable before generating the patch. Other revisions, Alpha Sapphire and physical hardware have not been play-tested for expansion. Back up saves before enabling or removing mods. Restore the matching archives and patch together.

An emulator test connected Littleroot (6) to New Littleroot (536) and then to a blank Open Field (540). Map 536 changed its second greeting using a flag. The NPC on 540 ran its own dialogue. Both return links worked, and map 6 ran its own greeting on return. The tests below create these fixtures on temporary copies. No test maps or game data ship in the application.

## Create a trainer animation

**Animation Studio** opens from the main header, including in practice mode. It reads an extracted Omega Ruby or Alpha Sapphire RomFS, or a previous mod's romfs folder containing the relevant archive. This window writes a separate LayeredFS mod. It works independently of the map editor's workspace and Save button.

1. Click **Open trainer**. Browse to the folder containing the `a` directory. For the male player choose **Overworld** entry **172** or **Battle** entry **27**. Select an action on the left. Overworld slot **3** is walking. Battle slot **7** plays the first send-out in the Route 101 starter battle in Omega Ruby. Slot 7 has 39 samples. A jump substituted there still uses the throw camera and Poké Ball cues. Other battles can use different slots. Only entries with a supported GF1 motion bank can open.
2. To animate inside the editor, scrub to a pose you like. Choose **New from this pose**, name your action and set its length. A 31-sample action spans one second at 30 fps. To edit an existing action, skip this step.
3. Pick a joint directly in the preview or use the joint list. Set the frame, enter rotation offsets in degrees or translation offsets in game units, then press **Set key**. A diamond marks each key for that joint. For example, set a forearm offset of 30 degrees in the middle of a new action and press **Play**. Offsets ease back to zero at the endpoints unless you key them. Use **Remove**, **Undo** or **Redo** to revise key edits.
4. Drag to orbit, Shift-drag to pan, scroll to zoom and double-click to reset. The preview draws a skeleton and head guide. Check the actual skin, equipment and floor contact in the game.
5. **Retime action** bakes the current offsets and changes the sample count. **Match slot** fits an action to the original duration. This is useful for walking because the game still controls how far the trainer moves each step. Review fast gestures and foot contact after retiming.
6. **Save action** writes a portable `.p3a`. This stores the resulting samples. Reopening the file gives you a new base for edits. Key handles and undo history last for the current editing session.
7. **Build mod** offers a destination slot. Select the existing action you want to replace, then choose a separate mod folder. The writer reopens the new archive, verifies the joint samples and checks the other records before completing. If a destination archive already exists, load that mod's romfs as your source and choose a different output folder. To stack multiple changes to the same archive, always start the next edit from the most recent output.

### Use Blender actions

Choose **Import action** and open a compatible `.blend` or a saved `.p3a`. Blender is only required to read a Blender project. On first use select your installed Blender executable. Choose an action from the list. The editor runs Blender in the background with automatic script execution disabled. Use trusted projects and bake any motion that needs custom drivers first. Use Blender 4.3 or later, preferably the version used to save the project.

Animate a matching ORAS trainer armature with the game's joint names, hierarchy, rest axes and scale. The exporter samples pose bones beneath Origin, including Origin for root motion, at one sample per Blender frame. Author at 30 fps. The target trainer controls the foot coordinate convention during direct import. The editor checks joint names. It does not retarget unrelated rigs or verify their bind transforms. Field and battle rigs are distinct.

For manual export, install `blender/porymap_animation.py` as a Blender add-on, select a compatible armature and its active action, then use **File → Export → Porymap3D Trainer Action**. Standalone export uses known rig identifiers. On a custom armature set the Boolean property `p3a_world_feet` to true for model-space foot targets or false for local feet. Direct import is recommended when you have the target game.

### Test the result

The output includes `romfs/a/0/2/1` for field motion or `romfs/a/1/3/3` for battle motion. Use your game's mod directory with the relative path starting at `romfs`. Keep a separate backup of any mod that already supplies the same archive. Restart the game and perform the original action. Remove the mod to revert.

Only skeletal animation changes. Existing scripts still decide which slot to play and for how long. An unused ID stores the motion but needs a game event to call it. A longer animation can be cut short or drift out of sync with sounds, camera cuts or face textures. Models, prop visibility, material tracks, hit timing and event scripts stay unchanged. Hardware limits can be tighter than the editor's 2–4096 sample range. Test your target build before sharing a patch.

## Paint a 2D layout and compile it into the game

1. Choose **Design map** in the main header. Choose **Example** to try River terrace. **New** starts a blank grass field. A design covers one 40 × 40 region.
2. In **Terrain**, select a brush and drag on the map. Use **Rectangle** for a rectangular patch and **Fill** for connected tiles. Right-click samples the active layer. Each stroke is one undo step. Ctrl+Z and Ctrl+Y undo and redo. Turn on **Grid** for tile edges.
3. In **Height**, paint a level from 0 to 6. Each level is 18 world units. The compiler generates cliff walls between levels. For a walkable slope, paint a matching stair brush on the higher tile beside a lower one. For a crossing, paint boardwalk tiles over the stream between level banks.
4. In **Objects**, filter the catalog for a building, tree or sign. Click the top-left tile of its footprint on flat ground. Red marks an overlap, uneven ground or a footprint outside the map. Use **Remove objects** to erase. Painting a new height under an object moves its whole footprint.
5. **Save layout** writes an editable `.p3l` file. It contains terrain, heights and object references only. Open the file on another machine with the same editor and your own game. **Rotate** and **Expand** control the schematic preview. Object symbols represent their type and footprint.
6. Close the designer, choose **Open game** and select a separate working copy of an extracted retail Omega Ruby or Alpha Sapphire RomFS. Keep the original untouched. Use a separate workspace folder. Select the destination zone, then return to **Design map**. You can also open any saved layout here.
7. Confirm the zone, region and cell displayed on the right. **NPCs & warps** marks characters in purple and existing warp anchors in orange. Hover for IDs. These markers belong to the destination and stay out of the saved layout. **Preview game model** (F3) builds the actual 3D terrain, objects, collision and movement in memory. Drag to orbit and scroll to zoom. OpenGL 2 is needed to render this view. Without it, the editor can still validate and compile.
8. **Compile to zone** replaces all 1,600 tiles, the 3D ground, collision, region props and additional movement and collision layers. It uses the zone's own cell and isolates a shared map. Agree to a private area copy if prompted to import textures. Decide whether to wire doors or signs. If you placed the buildings over existing entrances that lead to the rooms you want, choose **Skip** for door wiring to keep the original warps. The whole workspace is then packed into the working RomFS.
9. Review NPCs, triggers, door destinations, encounter tables and entrances. Existing records keep their original positions, even if you moved a house or changed its elevation. The door tile alone does not create a warp. Tall grass uses the zone's encounter settings. Check neighboring map edges and replace obsolete warps before testing. **File → Deploy to emulator (mod)** prepares the changes for play. Use a separate save for tests.

For a small edit that should preserve existing geometry, use **Terrain** on the main map. Use **Design map** for complete region replacement. The compiler targets existing game data and produces a mod for the original game.

## Try the movement controls without a game

1. The first launch opens Brookbend. Choose Open Field in the left list for a blank map.
2. Choose Tall grass on the right. Click or drag on the map to paint. Select Rectangle and drag from corner to corner to fill an area. Right-click with Brush or Rectangle to sample a tile. Each drag is one undo step.
3. Press Ctrl+Z to undo and Ctrl+Y to redo. Use the mouse wheel to zoom and Fit to see the whole map. Toggle Grid for cell boundaries or turn off Symbols to see flat movement colors.
4. Use Save practice or Ctrl+S. Reopen the map to see your work. Practice files live in Porymap3D/Practice under your user folder. Reset map restores the example. Save again to replace your saved layout.

Practice maps contain only movement data. Choose **Design map → Copy practice map** to convert the current movement grid. Conversion starts flat. Plain ground becomes grass and blocked cells become rock. Replace the cottage symbols with real objects and review paths and height before compiling. After setting up a game you can launch Porymap3D.exe with the --practice argument to return here.

## Edit an ORAS map

1. Back up your extracted game. Use a separate working copy. File > Pack Workspace writes archives back into the selected RomFS. Some terrain operations also repack archives. Keep your original dump separate.
2. Choose Open game or Ctrl+O. Import an image or select the extracted RomFS folder containing the a directory, then choose an empty workspace outside it. If you use pk3DS, close it before working on that copy and avoid editing the same archives in both at once.
3. Press Ctrl+F. Search by name or exact zone number, such as #5. Click a result or press Enter. If several zones share a map, make it independent before making changes meant for one zone.
4. Use Inspect, Brush or Rectangle for movement rules. Changing a movement tile does not change the 3D ground. The top-down symbols are a legend. A tree symbol marks a blocked tile and does not place a tree model. Check Tile data for the raw bytes. The included ORAS palette describes 19 common combinations. Unknown values may have approximate colors.
5. For visual work, use Terrain. Choose a brush or Buildings & decor. Review the preview with F3 and return to 2D with F2. Choose Apply to zone to commit the terrain preview. Ctrl+S alone does not apply terrain.
6. Save workspace with Ctrl+S. File > Deploy to emulator (mod) opens the deployment options. Test on a copy of your save, especially entrances, map edges, collision and encounters.

## Scope

The first target is ORAS. X/Y support inherited from CTRMap-F5 is limited to viewing and geometry. Generation 7 is unsupported. The Terrain painter works on one 40 × 40 region at a time. Expansion requires the matching 0.4 executable patch and is verified on the Omega Ruby build described above. Use the emulator to check the resulting gameplay in your destination zone.

## Credits and source

Modified on 2026-12-16 for Porymap3D, based on hdent1232/CTRMap-F5 at f7116f2, derived from HelloOO7's CTRMap. The upstream project references pk3DS research by Kaphotics and contributors. Porymap is the interface inspiration. This fork does not bundle pk3DS, Porymap or a game. The upstream self-updater is disabled.

Source and build instructions are at https://github.com/PKMN2K/Porymap3D . The editor is distributed under GPLv3. See LICENSE, docs/COMPONENTS.txt in the Windows package and the accompanying notices for FlatLaf 3.6.2, JOGL and GlueGen. FlatLaf is distributed under Apache 2.0.

## Optional check using a retail dump

After building the editor, run this command from the project folder. On Windows, separate the two classpath entries with a semicolon. The test creates its own copy of the required archives. It builds a sample layout, checks the preview against the packed files in a fresh workspace and compares the other original field entries.

```sh
java -ea -Xmx1536m -cp "build/classes:lib/*" ctrmap.tests.OrasLayoutRoundTrip /path/to/RomFS 6 --objects
```


Run these additional checks on a compatible retail project. The first tests both new maps and the connection to map 6. The other two check rollback, unused slots, new doorways and elevation after layout replacement.

```sh
java -ea -Xmx1536m -cp "build/classes:lib/*" ctrmap.tests.OrasMapWorkspaceRoundTrip /path/to/RomFS /path/to/ExeFS/code.bin
java -ea -Xmx1536m -cp "build/classes:lib/*" ctrmap.tests.OrasNewMapGuards /path/to/RomFS /path/to/ExeFS/code.bin
java -ea -Xmx1536m -cp "build/classes:lib/*" ctrmap.tests.OrasElevationRoundTrip /path/to/RomFS /path/to/ExeFS/code.bin
```
