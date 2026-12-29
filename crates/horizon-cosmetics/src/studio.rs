//! Fase 4 (nucleo): sesion del Vestidor / Skin Studio, independiente de la UI.
//!
//! Reune el armario (`skin_compositor`), los cosmeticos 3D (`cosmetics`) y las auras
//! (`particles`), cachea la textura compuesta (solo se recompone cuando cambia una prenda),
//! aplica la pose de caminar y dibuja la vista previa 3D en CPU con `crate::preview` (la misma
//! que usa el Wardrobe de escritorio). La UI Android y el gancho del juego consumen esta API.

use std::borrow::Cow;
use std::path::Path;
use std::sync::{Mutex, PoisonError};

use glam::{Mat4, Vec3};
use serde::{Deserialize, Serialize};

use crate::cosmetics::{AnchorBone, AnimationKind, CompiledCosmetic, CosmeticsCatalog, CosmeticSlot};
use crate::particles::AuraBatch;
use crate::preview::{self, Camera, Draw};
use crate::skin_compositor::{Composite, ModelType, Slot, Wardrobe, rgba_to_argb};
use crate::{Part, Pose, Texture};

/// Seleccion serializable del Vestidor (la consume la UI por JNI y el juego por archivo).
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct StudioSelection {
    pub base: String,
    pub trousers: String,
    pub shoes: String,
    pub top: String,
    pub accessories: String,
    pub headwear: String,
    /// Brazos de 3 px (slim) en vez de 4 px (default).
    pub slim: bool,
    pub cosmetic_head: String,
    pub cosmetic_wings: String,
    pub cosmetic_cape: String,
    pub aura: String,
}

impl Default for StudioSelection {
    fn default() -> Self {
        Self {
            base: "base_classic".into(),
            trousers: "trousers_denim".into(),
            shoes: "shoes_boots".into(),
            top: "top_tunic".into(),
            accessories: "acc_scarf".into(),
            headwear: "none".into(),
            slim: false,
            cosmetic_head: "none".into(),
            cosmetic_wings: "none".into(),
            cosmetic_cape: "none".into(),
            aura: "none".into(),
        }
    }
}

fn chosen(id: &str) -> bool {
    let t = id.trim();
    !t.is_empty() && !t.eq_ignore_ascii_case("none")
}

impl StudioSelection {
    /// Capas del armario elegidas, en el orden fijo de mezcla.
    pub fn layer_ids(&self) -> Vec<String> {
        let mut out = Vec::with_capacity(6);
        for id in [
            &self.base,
            &self.trousers,
            &self.shoes,
            &self.top,
            &self.accessories,
            &self.headwear,
        ] {
            if chosen(id) {
                out.push(id.clone());
            }
        }
        out
    }

    /// Id del cosmetico elegido para una ranura de cosméticos (`"none"` si ninguno).
    pub fn cosmetic_for(&self, slot: CosmeticSlot) -> &str {
        match slot {
            CosmeticSlot::Headwear3D => &self.cosmetic_head,
            CosmeticSlot::Wings => &self.cosmetic_wings,
            CosmeticSlot::Cape => &self.cosmetic_cape,
            CosmeticSlot::Aura => &self.aura,
        }
    }

    pub fn set_cosmetic(&mut self, slot: CosmeticSlot, id: &str) {
        let v = id.to_string();
        match slot {
            CosmeticSlot::Headwear3D => self.cosmetic_head = v,
            CosmeticSlot::Wings => self.cosmetic_wings = v,
            CosmeticSlot::Cape => self.cosmetic_cape = v,
            CosmeticSlot::Aura => self.aura = v,
        }
    }
}

/// Camara + animacion de la vista previa.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct PreviewView {
    pub yaw: f32,
    pub pitch: f32,
    pub zoom: f32,
    /// Fase del ciclo de caminar (0 = quieto, 1 = ciclo completo).
    pub walk: f32,
    /// Tiempo en segundos para animar cosméticos y auras.
    pub time: f32,
}

impl Default for PreviewView {
    fn default() -> Self {
        Self {
            yaw: 30.0,
            pitch: 10.0,
            zoom: 1.0,
            walk: 0.0,
            time: 0.0,
        }
    }
}

/// Imagen ARGB 0xAARRGGBB lista para `Bitmap.createBitmap` en Android.
#[derive(Clone, Debug, PartialEq)]
pub struct PreviewImage {
    pub width: u32,
    pub height: u32,
    pub argb: Vec<u32>,
}

pub const MAX_PREVIEW_SIDE: u32 = 1024;

/// Sesion del Vestidor: catalogos cargados + cache de composicion.
pub struct Studio {
    wardrobe: Wardrobe,
    cosmetics: CosmeticsCatalog,
    cache: Mutex<Option<(StudioSelection, Composite)>>,
}

impl Studio {
    pub fn embedded() -> Result<Self, String> {
        Ok(Self::new(Wardrobe::embedded()?, CosmeticsCatalog::embedded()?))
    }

    pub fn from_dirs(wardrobe_dir: &Path, cosmetics_dir: &Path) -> Result<Self, String> {
        Ok(Self::new(Wardrobe::from_dir(wardrobe_dir)?, CosmeticsCatalog::from_dir(cosmetics_dir)?))
    }

    pub fn new(wardrobe: Wardrobe, cosmetics: CosmeticsCatalog) -> Self {
        Self {
            wardrobe,
            cosmetics,
            cache: Mutex::new(None),
        }
    }

    pub fn wardrobe(&self) -> &Wardrobe {
        &self.wardrobe
    }

    pub fn cosmetics(&self) -> &CosmeticsCatalog {
        &self.cosmetics
    }

    /// Seleccion por defecto: capas marcadas `default` (Base clasica) y cosméticos ninguno.
    pub fn default_selection(&self) -> StudioSelection {
        let mut sel = StudioSelection::default();
        for slot in Slot::BLEND_ORDER {
            let pick = self
                .wardrobe
                .entries()
                .iter()
                .find(|e| e.slot == slot && e.default && (slot != Slot::Base || e.model_type == ModelType::Default))
                .or_else(|| self.wardrobe.entries().iter().find(|e| e.slot == slot && slot != Slot::Headwear));
            if let Some(entry) = pick {
                match slot {
                    Slot::Base => sel.base = entry.id.clone(),
                    Slot::Trousers => sel.trousers = entry.id.clone(),
                    Slot::Shoes => sel.shoes = entry.id.clone(),
                    Slot::Top => sel.top = entry.id.clone(),
                    Slot::Accessories => sel.accessories = entry.id.clone(),
                    Slot::Headwear => sel.headwear = entry.id.clone(),
                }
            }
        }
        sel.slim = false;
        sel.headwear = "none".into();
        sel.cosmetic_head = "none".into();
        sel.cosmetic_wings = "none".into();
        sel.cosmetic_cape = "none".into();
        sel.aura = "none".into();
        sel
    }

    /// JSON de catalogo para la UI: capas, cosméticos, ranuras y seleccion por defecto.
    pub fn catalog_json(&self) -> String {
        serde_json::json!({
            "layers": self.wardrobe.entries(),
            "cosmetics": self.cosmetics.items().iter().map(|c| &c.entry).collect::<Vec<_>>(),
            "default": self.default_selection(),
            "slots": ["Base", "Headwear", "Top", "Trousers", "Shoes", "Accessories", "Cosmetics"],
        })
        .to_string()
    }

    pub fn parse_selection(json: &str) -> Result<StudioSelection, String> {
        serde_json::from_str(json).map_err(|e| format!("seleccion: {e}"))
    }

    pub fn selection_json(sel: &StudioSelection) -> String {
        serde_json::to_string(sel).unwrap_or_else(|_| "{}".into())
    }

    /// Textura compuesta 64x64; se recompone solo si la seleccion cambio.
    pub fn compose(&self, sel: &StudioSelection) -> Result<Composite, String> {
        let mut cache = self.cache.lock().unwrap_or_else(PoisonError::into_inner);
        if let Some((key, value)) = cache.as_ref()
            && key == sel
        {
            return Ok(value.clone());
        }
        let model = if sel.slim { ModelType::Slim } else { ModelType::Default };
        let layers = sel.layer_ids();
        if !layers.iter().any(|id| self.wardrobe.entry(id).is_some_and(|e| e.slot == Slot::Base)) {
            return Err("la seleccion no tiene capa Base".into());
        }
        let composite = self.wardrobe.compose_as(&layers, model)?;
        *cache = Some((sel.clone(), composite.clone()));
        Ok(composite)
    }

    /// PNG 64x64 de la skin compuesta (el `skin.png` / `horizon-skin.png` que lee el juego).
    pub fn compose_png(&self, sel: &StudioSelection) -> Result<Vec<u8>, String> {
        self.compose(sel)?.encode_png()
    }

    /// Guarda la skin compuesta en `path`.
    pub fn save_skin(&self, sel: &StudioSelection, path: &Path) -> Result<(), String> {
        self.compose(sel)?.save_png(path)
    }

    /// Cosmético compilado elegido para `slot`, si lo hay.
    pub fn equipped(&self, sel: &StudioSelection, slot: CosmeticSlot) -> Option<&CompiledCosmetic> {
        let id = sel.cosmetic_for(slot);
        chosen(id).then(|| self.cosmetics.get(id)).flatten()
    }

    /// Poses del cuerpo para la fase de caminar `phase` (0 = reposo).
    pub fn walk_poses(&self, slim: bool, phase: f32) -> Vec<(String, Pose)> {
        walk_poses(&preview::player_model(slim), phase)
    }

    /// Dibuja la vista previa 3D (jugador con skin compuesta + cosméticos + aura) en CPU.
    pub fn render_preview(
        &self,
        sel: &StudioSelection,
        view: PreviewView,
        width: u32,
        height: u32,
    ) -> Result<PreviewImage, String> {
        if width == 0 || height == 0 || width > MAX_PREVIEW_SIDE || height > MAX_PREVIEW_SIDE {
            return Err(format!("tamano de vista previa invalido: {width}x{height}"));
        }
        let composite = self.compose(sel)?;
        let body = preview::player_model(sel.slim);
        let skin = Texture { width: 64, height: 64, rgba: composite.rgba };
        let poses = walk_poses(&body, view.walk);
        let ticks = view.time * 20.0;
        let zoom = view.zoom.clamp(1.0, Camera::MAX_ZOOM);
        let pitch = view.pitch.clamp(Camera::MIN_PITCH, Camera::MAX_PITCH);
        let camera = Camera { yaw: view.yaw.rem_euclid(360.0), pitch, zoom };

        let mut draws: Vec<Draw<'_>> = Vec::with_capacity(6);
        draws.push(Draw {
            root: Cow::Borrowed(&body),
            base: Mat4::IDENTITY,
            texture: &skin,
            poses: poses.clone(),
            alpha: 1.0,
        });
        for slot in [CosmeticSlot::Cape, CosmeticSlot::Wings, CosmeticSlot::Headwear3D] {
            let Some(c) = self.equipped(sel, slot) else { continue };
            let Some(root) = &c.root else { continue };
            let Some(base) = preview::posed_matrix(&body, Mat4::IDENTITY, c.entry.anchor_bone.part_name(), &poses) else {
                continue;
            };
            let c_poses = if c.entry.animation == AnimationKind::Orbit {
                Vec::new()
            } else {
                c.animate(ticks + c.phase * 40.0)
            };
            draws.push(Draw {
                root: Cow::Borrowed(root),
                base,
                texture: &c.texture,
                poses: c_poses,
                alpha: 1.0,
            });
        }
        // Aura: particulas como tarjetas brillantes alrededor del torso.
        if let Some(aura_entry) = self.equipped(sel, CosmeticSlot::Aura)
            && let Some(batch) = AuraBatch::new(aura_entry.id(), true)
        {
            let points = batch.points(view.time);
            let rot = Mat4::from_rotation_x(pitch.to_radians()) * Mat4::from_rotation_y(camera.yaw.to_radians());
            let inv = rot.inverse();
            let right = inv.transform_vector3(Vec3::X);
            let up = inv.transform_vector3(Vec3::Y);
            let mut aura_part = Part {
                name: "aura".into(),
                pose: [0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0],
                faces: Vec::with_capacity(points.len()),
                children: Vec::new(),
            };
            for p in &points {
                let c = Vec3::new(p.position[0], p.position[1] + 8.0, p.position[2]);
                let h = p.size * 0.5;
                let corner = |sx: f32, sy: f32| c + right * (sx * h) + up * (sy * h);
                let a = corner(-1.0, -1.0);
                let b = corner(1.0, -1.0);
                let cc = corner(1.0, 1.0);
                let d = corner(-1.0, 1.0);
                aura_part.faces.push(crate::Face {
                    // La vista previa recorta alfa < 128: sprite de estrella/diamante.
                    normal: [0.0, 0.0, -1.0],
                    vertices: [
                        [a.x, a.y, a.z, 0.0, 0.0],
                        [b.x, b.y, b.z, 1.0, 0.0],
                        [cc.x, cc.y, cc.z, 1.0, 1.0],
                        [d.x, d.y, d.z, 0.0, 1.0],
                    ],
                });
            }
            draws.push(Draw {
                root: Cow::Owned(aura_part),
                base: Mat4::IDENTITY,
                texture: &aura_entry.texture,
                poses: Vec::new(),
                alpha: 1.0,
            });
        }
        let image = preview::render(&draws, width, height, &camera);
        Ok(PreviewImage {
            width: image.width,
            height: image.height,
            argb: rgba_to_argb(&image.rgba),
        })
    }
}

/// Pose de caminar: piernas y brazos alternos alrededor de su pivote + ligero balanceo.
pub fn walk_poses(body: &Part, phase: f32) -> Vec<(String, Pose)> {
    let t = phase * std::f32::consts::TAU;
    let swing = t.sin();
    let rest_of = |name: &str| body.children.iter().find(|c| c.name == name).map(|p| p.pose);
    let mut out = Vec::with_capacity(5);
    let mut put = |name: &str, add_x_rot: f32, add_y: f32| {
        if let Some(rest) = rest_of(name) {
            let mut pose = rest;
            pose[3] += add_x_rot;
            pose[1] += add_y;
            out.push((name.to_string(), pose));
        }
    };
    put("right_leg", swing * 0.62, 0.0);
    put("left_leg", -swing * 0.62, 0.0);
    put("right_arm", -swing * 0.52, 0.0);
    put("left_arm", swing * 0.52, 0.0);
    put("body", 0.0, (2.0 * t).sin().abs() * 0.35);
    out
}

/// Atajo: los ids de cosmeticos equipados (para archivos de equipamiento del juego).
pub fn equipped_ids(sel: &StudioSelection) -> Vec<String> {
    let mut ids = Vec::new();
    for slot in CosmeticSlot::ALL {
        let id = sel.cosmetic_for(slot);
        if chosen(id) {
            ids.push(id.to_string());
        }
    }
    ids
}

/// Comprueba que un ancla pertenece al conjunto esperado por la UI (utilidad de tests/validacion).
pub fn anchor_matches(c: &CompiledCosmetic) -> bool {
    matches!(
        (c.entry.anchor_bone, c.entry.slot),
        (AnchorBone::Head, CosmeticSlot::Headwear3D)
            | (AnchorBone::Body | AnchorBone::Waist, CosmeticSlot::Wings | CosmeticSlot::Cape | CosmeticSlot::Aura)
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn catalog_json_lists_layers_cosmetics_and_default() {
        let studio = Studio::embedded().unwrap();
        let text = studio.catalog_json();
        let v: serde_json::Value = serde_json::from_str(&text).unwrap();
        assert!(v["layers"].as_array().unwrap().len() >= 10);
        assert_eq!(v["cosmetics"].as_array().unwrap().len(), 5);
        let sel: StudioSelection = serde_json::from_value(v["default"].clone()).unwrap();
        assert_eq!(sel.base, "base_classic");
        assert_eq!(sel.slim, false);
        assert_eq!(sel.aura, "none");
        let comp = studio.compose(&sel).unwrap();
        assert_eq!(comp.rgba.len(), crate::skin_compositor::PIXELS);
    }

    #[test]
    fn selection_json_round_trips_and_unknown_layer_fails() {
        let studio = Studio::embedded().unwrap();
        let mut sel = studio.default_selection();
        sel.slim = true;
        sel.top = "top_hoodie".into();
        sel.cosmetic_head = "crown".into();
        sel.cosmetic_wings = "wings".into();
        sel.aura = "aura_gold".into();
        let json = Studio::selection_json(&sel);
        let back = Studio::parse_selection(&json).unwrap();
        assert_eq!(sel, back);
        assert_eq!(back.cosmetic_for(CosmeticSlot::Headwear3D), "crown");
        let comp_slim = studio.compose(&back).unwrap();
        assert_eq!(comp_slim.model, ModelType::Slim);
        // Quitar el Base es error
        let mut bad = sel.clone();
        bad.base = "none".into();
        assert!(studio.compose(&bad).is_err());
        // Cosmético inexistente: equipar no devuelve nada (no rompe la vista previa)
        let mut bad_c = sel.clone();
        bad_c.cosmetic_head = "missing".into();
        assert!(studio.equipped(&bad_c, CosmeticSlot::Headwear3D).is_none());
        assert!(studio.render_preview(&bad_c, PreviewView::default(), 160, 200).is_ok());
        assert_eq!(equipped_ids(&back), vec!["crown".to_string(), "wings".to_string(), "aura_gold".to_string()]);
        let mut none = back.clone();
        none.cosmetic_head = "none".into();
        none.cosmetic_wings = "none".into();
        none.aura = "none".into();
        assert!(equipped_ids(&none).is_empty());
    }

    #[test]
    fn preview_draws_skin_walk_and_cosmetics() {
        let studio = Studio::embedded().unwrap();
        let sel = studio.default_selection();
        let img = studio.render_preview(&sel, PreviewView::default(), 180, 240).unwrap();
        assert_eq!((img.width, img.height), (180, 240));
        assert_eq!(img.argb.len(), 180 * 240);
        let opaque = img.argb.iter().filter(|p| (**p >> 24) != 0).count();
        assert!(opaque > 1500, "la skin debe ocupar pixeles: {opaque}");
        // Caminar cambia la silueta (piernas/brazos) respecto al reposo.
        let walk = studio
            .render_preview(&sel, PreviewView { walk: 0.25, ..PreviewView::default() }, 180, 240)
            .unwrap();
        assert_ne!(walk.argb, img.argb);
        // Corona + alas + aura anaden pixeles y colores propios fuera del cuerpo.
        let mut full = sel.clone();
        full.cosmetic_head = "crown".into();
        full.cosmetic_wings = "wings".into();
        full.cosmetic_cape = "cape_royal".into();
        full.aura = "aura_frost".into();
        let with = studio
            .render_preview(&full, PreviewView { time: 0.4, ..PreviewView::default() }, 180, 240)
            .unwrap();
        let opaque_full = with.argb.iter().filter(|p| (**p >> 24) != 0).count();
        assert!(opaque_full > opaque + 80, "cosméticos visibles: {opaque} -> {opaque_full}");
        assert_ne!(with.argb, img.argb);
        // Nuestra piel compuesta se llama 64x64 y el PNG se puede guardar.
        let png = studio.compose_png(&sel).unwrap();
        let (w, h, _) = crate::skin_compositor::decode_png_rgba(&png).unwrap();
        assert_eq!((w, h), (64, 64));
        let dir = std::env::temp_dir().join(format!("horizon_studio_test_{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        studio.save_skin(&sel, &dir.join("skin.png")).unwrap();
        assert!(dir.join("skin.png").is_file());
        let _ = std::fs::remove_dir_all(&dir);
        // La cache devuelve exactamente lo mismo al repetir.
        assert_eq!(studio.compose(&sel).unwrap().rgba, studio.compose(&sel).unwrap().rgba);
    }
}
