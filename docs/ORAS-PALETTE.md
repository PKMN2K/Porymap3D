# ORAS movement palette

The movement view colors each tile by its four behavior bytes. The 19 entries in `OrasTileset.mets` cover the 18 distinct combinations used by CTRMap-F5’s `TilePalette` plus one blocked furniture type. Additional combinations may appear in real maps. Check the four bytes when a tile has no exact label.

The terrain painter stores the visual material separately. Grass and dirt paths share the same walkable bytes. Rocks, doors and empty boundaries share the same blocked bytes. Changing a movement tile alone leaves textures, 3D geometry, collision height, encounter tables and warp destinations unchanged.

In the Brookbend practice map, yellow sand marks the paths and brown boardwalk tiles mark the bridge and pier. The two cottage symbols use orange furniture tiles, indoor flooring and dark blocked tiles to demonstrate the palette. They have no attached buildings or events.

| Movement tile | Bytes in file order | Editor color |
|---|---|---|
| Bike rail | `60 00 00 00` | `#494563` |
| Blocked | `21 00 00 01` | `#23534A` |
| Boardwalk | `28 00 00 00` | `#BB7847` |
| Cave floor | `24 00 00 24` | `#7C7B88` |
| Deep sand | `20 A0 0A 07` | `#DBAE64` |
| Furniture | `01 00 0E D4` | `#E47F5C` |
| Ice | `24 00 00 2D` | `#D0F4FF` |
| Indoor floor | `04 00 00 00` | `#FFF7D9` |
| Ledge down | `21 00 00 75` | `#667744` |
| Ledge left | `21 00 02 73` | `#7D8A42` |
| Ledge right | `21 00 02 72` | `#759A44` |
| Sand | `20 80 0A 02` | `#F5D28A` |
| Stairs N-S | `20 00 00 6C` | `#B35C41` |
| Stairs up east | `20 00 00 6A` | `#D98C5F` |
| Stairs up west | `20 00 00 69` | `#D67857` |
| Tall grass | `06 00 18 3D` | `#479464` |
| Walkable ground | `20 00 00 00` | `#A5D690` |
| Water | `06 00 1A 3D` | `#348FCA` |
| Waterfall | `23 00 1A 40` | `#74CDE4` |

Run `ctrmap.tests.DemoMapTest` to check the palette against every movement brush and to exercise the temporary region without a game. With a display available it also checks panel rendering, undo, redo, saving, reopening and resetting.
