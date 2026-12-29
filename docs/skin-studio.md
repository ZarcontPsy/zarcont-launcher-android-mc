# Skin Studio & 3D cosmetics (Android offline wardrobe)

Local, offline-first wardrobe for the Android port: layered 64×64 skin composition, Bedrock /
Blockbench `.geo.json` 3D cosmetics attached to player bones, instanced aura particles and a
touch Wardrobe screen backed by Rust (no WebView, no JS, no new `thread_local!`).

## Modules (`crates/horizon-cosmetics/src/`)

| Module | Phase | What it does |
|---|---|---|
| `skin_compositor.rs` | 1 | Loads `wardrobe.json`, blends selected layers in CPU in the fixed order **Base → Trousers → Shoes → Top → Accessories → Headwear** (straight-alpha src-over), converts arms between Default (4 px) and Slim (3 px), encodes/decodes PNG (64×64, plus 64×32 legacy widening), exports `skin.png`. |
| `geo.rs` | 2 | Light Bedrock/Blockbench parser: `minecraft:geometry` object or list, `texture_width/height`, bones (`name`, `parent`, `pivot`, `rotation`) and cubes (`origin`, `size`, `pivot`, `rotation`, `inflate`, `mirror`, box `uv: [u,v]` or per-face `north/south/east/west/up/down` with `uv`/`uv_size`). Bakes one `Part` tree plus a single static `StaticMesh` (vertices + indices). |
| `cosmetics.rs` | 2 | Reads `cosmetics.json` (`Headwear3D/Wings/Cape/Aura`, anchors `Head/Body/LeftArm/RightArm/Waist`, model/texture/animation) and compiles each item once into a `CompiledCosmetic` (static mesh + texture + phase + bone poses per tick). Includes `procedural_crown` / `procedural_wings` examples with no external files. |
| `particles.rs` | 3 | `AuraBatch`: preallocated instance data for circular/spherical orbits with deterministic opacity flicker driven only by `time`; `MAX_PARTICLES_PER_PLAYER = 48`, Android budget `44`. `AURA_WGSL` holds the instancing vertex shader. |
| `studio.rs` | 4 | `Studio`: selection (`StudioSelection` JSON), cached composition (recomputed only when a layer changes), walk poses, CPU 3D preview (`preview.rs`), PNG export, catalogue JSON for the UI. |

Embedded assets live under `crates/horizon-cosmetics/assets/wardrobe/` (14 PNG layers + `wardrobe.json`)
and `assets/cosmetics/` (textures, `.geo.json` models and `cosmetics.json`), embedded with
`include_bytes!`/`include_str!`; directory loaders (`Wardrobe::from_dir`, `CosmeticsCatalog::from_dir`)
allow local overrides.

## Game hook

`crates/horizon-client/src/game/interface/cosmetics/wardrobe.rs` reads
`wardrobe-equipped.json` from the game folder once per second and draws the equipped items on the
window's own player through the existing player hooks: `PlayerDraw::draw` on the anchored bone
(`Head` / `Body` / arms) for crown, wings and cape, and `PlayerDraw::particles` (engine batch) for
the aura with at most 44 particles. Textures are uploaded once to the atlas through `SpriteStore`.

## Android UI and JNI

`SkinNative.java` loads `libhorizon.so` and exposes `catalog()`, `defaultSelection()`,
`composeSkin(selection)`, `preview(selection, yaw, pitch, zoom, walk, time, w, h)` and `version()`
implemented in `wardrobe.rs` (JNI crate already used by the Android target). `WardrobeActivity`
reuses `Ui.java` / `Ui.Backdrop`:

- 3D preview drawn in Rust on CPU only when something changes (drag, pinch/zoom buttons, selection,
  or about 15 fps while **Caminar** is on); drag rotates, two-finger pinch and −/+ zoom.
- Tabs **Base, Headwear, Top, Trousers, Shoes, Accessories, Cosméticos**; Default/Slim toggle;
  **Guardar skin (64×64)** writes `horizon-skin.png`, `horizon-skin.txt` and
  `wardrobe-equipped.json` and adds the skin to recent skins. The game picks the skin up live
  (`local_skin.rs`) and the equipped cosmetics on the next second.

## Tests

```sh
cargo test -p horizon-cosmetics --lib          # 40+ unit tests incl. new module tests
cargo run -p horizon-cosmetics --example studio_preview -- out.png full skin.png
```

`studio_preview` renders the full Wardrobe preview (layers + crown/wings/cape/aura) with the Rust
CPU renderer and writes the composed 64×64 skin. Unit tests cover blend order, alpha, Default/Slim
round-trip, PNG save/load, geo parsing (box/per-face UV, hierarchy, errors), compiled static mesh
counts/animation, particle budget/orbits/WGSL, catalogue JSON and preview rendering with walk and
cosmetics. Compile the Android target with `cargo ndk -t arm64-v8a -P 26 check -p horizon-android --profile release`.

## Notes and limits

- The wardrobe is local art (generated for Horizon, no Mojang files). The launcher's desktop
  Wardrobe and network cosmetics service are untouched; local equipped items draw on the own player
  in addition to server cosmetics.
- Preview rendering is CPU rasterisation (reusing `preview.rs`); it is intentionally capped at
  460 px and coalesces frames, while in-game rendering uses the engine's GPU skin/particle paths.
- `.geo.json` coordinates use player-model pixels (1/16 block, y down) in the anchor bone space;
  box UV follows Minecraft's unwrap and per-face UV accepts Blockbench's face names.
