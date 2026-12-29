//! Armario 3D offline (Fases 2-4 en el juego): dibuja los cosmeticos de
//! `assets/cosmetics/cosmetics.json` equipados por el jugador propio (corona, alas, capa) sobre
//! su hueso con `PlayerDraw::draw` y las auras con `PlayerDraw::particles` (lote del motor,
//! <= 44 particulas en Android). Lee `wardrobe-equipped.json` de la carpeta del juego (lo
//! escribe la pantalla Wardrobe) una vez por segundo.
//!
//! Tambien exporta las funciones JNI `SkinNative.*` que usa `WardrobeActivity.java`:
//! catalogo, seleccion por defecto, composicion PNG 64x64 y vista previa 3D en CPU.

use super::*;
use horizon_cosmetics::cosmetics::{CompiledCosmetic, CosmeticSlot, CosmeticsCatalog};
use horizon_cosmetics::particles::{AuraBatch, AuraPoint, MAX_PARTICLES_PER_PLAYER};
use horizon_cosmetics::studio::{Studio, StudioSelection};
use horizon_cosmetics::Texture;
use horizon_hooks::players::{
    Bone as HookBone, Frame, Light, Look, Mesh as HookMesh, Particle, Pass, PlayerDraw, PlayerModel,
    Quad, SpriteStore,
};
use std::collections::HashMap;
use std::sync::{Mutex, OnceLock, PoisonError};
use std::time::{Duration, Instant, SystemTime};

const EQUIPPED_FILE: &str = "wardrobe-equipped.json";
const SPRITE_BASE: u64 = 0x4C57_0000_0000_0000;

fn fnv1a(bytes: &[u8]) -> u32 {
    let mut h = 2_166_136_261u32;
    for &b in bytes {
        h ^= u32::from(b);
        h = h.wrapping_mul(16_777_619);
    }
    h
}

fn sprite_id(texture_path: &str) -> u64 {
    SPRITE_BASE | (u64::from(fnv1a(texture_path.as_bytes())) & 0x0FFF_FFFF)
}

struct Local {
    catalog: Option<std::sync::Arc<CosmeticsCatalog>>,
    equipped: StudioSelection,
    stamp: Option<SystemTime>,
    checked: Option<Instant>,
    aura: Option<AuraBatch>,
    meshes: HashMap<String, std::sync::Arc<HookMesh>>,
    particles: Vec<Particle>,
    points: Vec<AuraPoint>,
}

impl Default for Local {
    fn default() -> Self {
        Self {
            catalog: None,
            equipped: StudioSelection::default(),
            stamp: None,
            checked: None,
            aura: None,
            meshes: HashMap::new(),
            particles: Vec::with_capacity(MAX_PARTICLES_PER_PLAYER),
            points: Vec::with_capacity(MAX_PARTICLES_PER_PLAYER),
        }
    }
}

fn local() -> &'static Mutex<Local> {
    static LOCAL: OnceLock<Mutex<Local>> = OnceLock::new();
    LOCAL.get_or_init(|| Mutex::new(Local::default()))
}

fn equipped_path() -> std::path::PathBuf {
    std::env::current_dir().unwrap_or_default().join(EQUIPPED_FILE)
}

impl Local {
    /// Relee `wardrobe-equipped.json` como mucho una vez por segundo.
    fn refresh(&mut self) {
        let now = Instant::now();
        if self.checked.is_some_and(|t| now.duration_since(t) < Duration::from_secs(1)) {
            return;
        }
        self.checked = Some(now);
        let path = equipped_path();
        let stamp = std::fs::metadata(&path).and_then(|m| m.modified()).ok();
        if stamp == self.stamp {
            return;
        }
        self.stamp = stamp;
        let next = std::fs::read_to_string(&path)
            .ok()
            .and_then(|text| serde_json::from_str::<StudioSelection>(&text).ok())
            .unwrap_or_default();
        if next.aura != self.equipped.aura {
            self.aura = AuraBatch::new(&next.aura, true);
        }
        if next.cosmetic_head != self.equipped.cosmetic_head
            || next.cosmetic_wings != self.equipped.cosmetic_wings
            || next.cosmetic_cape != self.equipped.cosmetic_cape
        {
            self.meshes.clear();
        }
        self.equipped = next;
    }

    fn catalog(&mut self) -> Option<std::sync::Arc<CosmeticsCatalog>> {
        if self.catalog.is_none() {
            self.catalog = CosmeticsCatalog::embedded().ok().map(std::sync::Arc::new);
        }
        self.catalog.clone()
    }
}

/// Rellena 64x64 RGBA (los sprites del atlas del juego son 64x64).
fn rgba64(tex: &Texture) -> Vec<u8> {
    if tex.width == 64 && tex.height == 64 {
        return tex.rgba.clone();
    }
    let mut out = vec![0u8; 64 * 64 * 4];
    let w = tex.width.min(64) as usize;
    for y in 0..tex.height.min(64) as usize {
        out[y * 64 * 4..y * 64 * 4 + w * 4].copy_from_slice(&tex.rgba[y * w * 4..y * w * 4 + w * 4]);
    }
    out
}

fn hook_mesh(part: &horizon_cosmetics::Part) -> HookMesh {
    HookMesh::new(
        part.name.clone(),
        part.pose,
        part.faces
            .iter()
            .map(|f| Quad::new(f.normal, f.vertices))
            .collect(),
        part.children.iter().map(hook_mesh).collect(),
    )
}

fn hook_bone(slot: CosmeticSlot, c: &CompiledCosmetic) -> HookBone {
    use horizon_cosmetics::cosmetics::AnchorBone::*;
    let _ = slot;
    match c.entry.anchor_bone {
        Head => HookBone::Head,
        Body | Waist => HookBone::Body,
        LeftArm => HookBone::LeftArm,
        RightArm => HookBone::RightArm,
    }
}

/// Hooks ligeros del armario offline (se registran cuando el servicio de cosmeticos de red
/// esta apagado, p. ej. Android sin horizon-extras).
pub(super) struct LocalHooks;
pub(super) static LOCAL_HOOKS: LocalHooks = LocalHooks;

impl horizon_hooks::Hooks for LocalHooks {
    fn frame(&self, _frame: &Frame, sprites: &mut dyn SpriteStore) {
        frame(sprites);
    }

    fn player_layers(&self, model: &PlayerModel, draw: &mut dyn PlayerDraw) {
        player_layers(model, draw);
    }
}

/// Sube al atlas las texturas de los cosmeticos/auras equipados (frame).
pub(super) fn frame(store: &mut dyn SpriteStore) {
    let mut st = local().lock().unwrap_or_else(PoisonError::into_inner);
    st.refresh();
    let Some(cat) = st.catalog() else { return };
    for slot in CosmeticSlot::ALL {
        let id = st.equipped.cosmetic_for(slot);
        if let Some(c) = cat.get(id) {
            let sid = sprite_id(&c.entry.texture_path);
            if !store.has(sid) {
                store.put(sid, rgba64(&c.texture));
            }
        }
    }
}

/// Dibuja los cosmeticos y el aura del jugador propio.
pub(super) fn player_layers(m: &PlayerModel, draw: &mut dyn PlayerDraw) {
    if m.kind != Kind::Own || m.invisible {
        return;
    }
    let mut guard = local().lock().unwrap_or_else(PoisonError::into_inner);
    let st = &mut *guard;
    st.refresh();
    if st.catalog.is_none() {
        st.catalog = CosmeticsCatalog::embedded().ok().map(std::sync::Arc::new);
    }
    let Local {
        catalog,
        equipped,
        aura,
        meshes,
        particles,
        points,
        ..
    } = st;
    let Some(cat) = catalog.as_ref() else { return };
    // Aura: lote preasignado (<= 44 particulas); sin asignaciones por frame.
    if let Some(batch) = aura.as_ref()
        && let Some(aura_entry) = cat.get(equipped.cosmetic_for(CosmeticSlot::Aura))
        && let Some(uv) = draw.sprite(sprite_id(&aura_entry.entry.texture_path))
    {
        let view = draw.view();
        let right = glam::Vec3::from_array(view.right);
        let up = glam::Vec3::from_array(view.up);
        let base = glam::Mat4::from_cols_array_2d(&draw.base());
        let center = base * glam::Mat4::from_translation(glam::Vec3::new(0.0, 8.0 / 16.0, 0.0));
        batch.write_points(draw.ticks() / 20.0, points);
        particles.clear();
        for point in points.iter() {
            if particles.len() >= MAX_PARTICLES_PER_PLAYER {
                break;
            }
            let at = center.transform_point3(glam::Vec3::from_array(point.position) / 16.0);
            let half = point.size / 32.0;
            let r = right * half;
            let u = up * half;
            particles.push(Particle::new(
                [
                    (at - r - u).to_array(),
                    (at + r - u).to_array(),
                    (at + r + u).to_array(),
                    (at - r + u).to_array(),
                ],
                [[0.0, 1.0], [1.0, 1.0], [1.0, 0.0], [0.0, 0.0]],
                point.alpha,
            ));
        }
        draw.particles(uv, particles, Light::Full);
    }
    if draw.pass() == Pass::FirstPerson {
        return;
    }
    let ticks = draw.ticks();
    for slot in [CosmeticSlot::Cape, CosmeticSlot::Wings, CosmeticSlot::Headwear3D] {
        let id = equipped.cosmetic_for(slot);
        let Some(c) = cat.get(id) else { continue };
        let Some(root) = c.root.as_ref() else { continue };
        let Some(matrix) = draw.bone(hook_bone(slot, c)) else { continue };
        let Some(uv) = draw.sprite(sprite_id(&c.entry.texture_path)) else { continue };
        let mesh = if let Some(mesh) = meshes.get(&c.entry.id) {
            mesh.clone()
        } else {
            let mesh = std::sync::Arc::new(hook_mesh(root));
            meshes.insert(c.entry.id.clone(), mesh.clone());
            mesh
        };
        let poses = c.animate(ticks + c.phase * 40.0);
        draw.draw(&mesh, matrix, Look::new(uv), &mut |p| {
            for (name, pose) in &poses {
                *p.pose(name) = *pose;
            }
        });
    }
}

// ------------------------------------------------------------------ JNI (WardrobeActivity.java)

#[cfg(target_os = "android")]
mod jni_bridge {
    use super::*;
    use horizon_cosmetics::studio::PreviewView;
    use jni::JNIEnv;
    use jni::objects::{JClass, JString};
    use jni::sys::{jbyteArray, jfloat, jint, jintArray, jstring};

    fn studio() -> &'static Mutex<Option<Studio>> {
        static STUDIO: OnceLock<Mutex<Option<Studio>>> = OnceLock::new();
        STUDIO.get_or_init(|| Mutex::new(Studio::embedded().ok()))
    }

    fn with_studio<R>(f: impl FnOnce(&Studio) -> R) -> Option<R> {
        let guard = studio().lock().unwrap_or_else(PoisonError::into_inner);
        guard.as_ref().map(f)
    }

    fn java_string(env: &mut JNIEnv, s: &JString) -> String {
        env.get_string(s).map(Into::into).unwrap_or_default()
    }

    /// Catalogo JSON: capas, cosmeticos, ranuras y seleccion por defecto.
    #[unsafe(no_mangle)]
    pub extern "system" fn Java_dev_horizonlab_horizon_SkinNative_catalog<'a>(
        env: JNIEnv<'a>,
        _class: JClass,
    ) -> jstring {
        let json = with_studio(|s| s.catalog_json()).unwrap_or_else(|| "{}".into());
        env.new_string(json)
            .map(|s| s.into_raw())
            .unwrap_or(std::ptr::null_mut())
    }

    /// Seleccion por defecto serializada.
    #[unsafe(no_mangle)]
    pub extern "system" fn Java_dev_horizonlab_horizon_SkinNative_defaultSelection<'a>(
        env: JNIEnv<'a>,
        _class: JClass,
    ) -> jstring {
        let json = with_studio(|s| Studio::selection_json(&s.default_selection()))
            .unwrap_or_else(|| "{}".into());
        env.new_string(json)
            .map(|s| s.into_raw())
            .unwrap_or(std::ptr::null_mut())
    }

    /// PNG 64x64 de la skin compuesta para la seleccion JSON dada.
    #[unsafe(no_mangle)]
    pub extern "system" fn Java_dev_horizonlab_horizon_SkinNative_composeSkin<'a>(
        mut env: JNIEnv<'a>,
        _class: JClass,
        selection: JString,
    ) -> jbyteArray {
        let json = java_string(&mut env, &selection);
        let png = with_studio(|s| {
            Studio::parse_selection(&json).and_then(|sel| s.compose_png(&sel))
        })
        .unwrap_or_else(|| Err("catalogo no disponible".into()));
        match png {
            Ok(bytes) => env
                .byte_array_from_slice(&bytes)
                .map(|a| a.into_raw())
                .unwrap_or(std::ptr::null_mut()),
            Err(e) => {
                log::warn!("Horizon wardrobe: composeSkin: {e}");
                std::ptr::null_mut()
            }
        }
    }

    /// Vista previa 3D: devuelve width*height enteros ARGB.
    #[unsafe(no_mangle)]
    pub extern "system" fn Java_dev_horizonlab_horizon_SkinNative_preview<'a>(
        mut env: JNIEnv<'a>,
        _class: JClass,
        selection: JString,
        yaw: jfloat,
        pitch: jfloat,
        zoom: jfloat,
        walk: jfloat,
        time: jfloat,
        width: jint,
        height: jint,
    ) -> jintArray {
        let json = java_string(&mut env, &selection);
        let view = PreviewView {
            yaw,
            pitch,
            zoom,
            walk,
            time,
        };
        let image = with_studio(|s| {
            Studio::parse_selection(&json).and_then(|sel| {
                s.render_preview(&sel, view, width.max(0) as u32, height.max(0) as u32)
            })
        })
        .unwrap_or_else(|| Err("catalogo no disponible".into()));
        match image {
            Ok(img) => {
                let pixels: Vec<jint> = img.argb.iter().map(|&p| p as jint).collect();
                match env.new_int_array(pixels.len() as jint) {
                    Ok(arr) => {
                        if let Err(e) = env.set_int_array_region(&arr, 0, &pixels) {
                            log::warn!("Horizon wardrobe: preview region: {e}");
                        }
                        arr.into_raw()
                    }
                    Err(e) => {
                        log::warn!("Horizon wardrobe: preview array: {e}");
                        std::ptr::null_mut()
                    }
                }
            }
            Err(e) => {
                log::warn!("Horizon wardrobe: preview: {e}");
                std::ptr::null_mut()
            }
        }
    }

    /// Marca de compilacion para comprobar que el puente JNI viaja en libhorizon.so.
    #[unsafe(no_mangle)]
    pub extern "system" fn Java_dev_horizonlab_horizon_SkinNative_version<'a>(
        env: JNIEnv<'a>,
        _class: JClass,
    ) -> jstring {
        let v = format!("wardrobe/{}", env!("CARGO_PKG_VERSION"));
        env.new_string(v).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
    }
}
