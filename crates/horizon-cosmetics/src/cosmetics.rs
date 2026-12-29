//! Fase 2 (catalogo y malla): `cosmetics.json` local -> cosmeticos compilados una vez.
//!
//! Cada entrada declara `slot` (`Headwear3D | Wings | Cape | Aura`), `anchor_bone`
//! (`Head | Body | LeftArm | RightArm | Waist`), su `.geo.json`, su textura y una animacion
//! simple (`none | flap | bob | sway | orbit`). Al cargar se parsea el `.geo.json` a un arbol
//! `Part` (huesos con pivote/rotacion) y se compila a UNA malla estatica (vertices + indices)
//! por cosmetico; las animaciones se aplican sólo al dibujar (poses por hueso), nunca
//! reconstruyendo la malla. Incluye ejemplos procedurales (corona y alas) que no dependen de
//! archivos externos.

use std::path::Path;

use serde::{Deserialize, Serialize};

use crate::geo::{GeoModel, StaticMesh, parse_geo};
use crate::item::{Face, Part, Texture, cube_faces};
use crate::Pose;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub enum CosmeticSlot {
    Headwear3D,
    Wings,
    Cape,
    Aura,
}

impl CosmeticSlot {
    pub const ALL: [CosmeticSlot; 4] = [
        CosmeticSlot::Headwear3D,
        CosmeticSlot::Wings,
        CosmeticSlot::Cape,
        CosmeticSlot::Aura,
    ];

    pub fn key(self) -> &'static str {
        match self {
            CosmeticSlot::Headwear3D => "Headwear3D",
            CosmeticSlot::Wings => "Wings",
            CosmeticSlot::Cape => "Cape",
            CosmeticSlot::Aura => "Aura",
        }
    }
}

/// Hueso del jugador al que se ancla el cosmético.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub enum AnchorBone {
    Head,
    Body,
    LeftArm,
    RightArm,
    Waist,
}

impl AnchorBone {
    pub fn key(self) -> &'static str {
        match self {
            AnchorBone::Head => "Head",
            AnchorBone::Body => "Body",
            AnchorBone::LeftArm => "LeftArm",
            AnchorBone::RightArm => "RightArm",
            AnchorBone::Waist => "Waist",
        }
    }

    /// Nombre de la parte del modelo de jugador (`preview::player_model` / `BODY_PARTS`).
    pub fn part_name(self) -> &'static str {
        match self {
            AnchorBone::Head => "head",
            AnchorBone::Body | AnchorBone::Waist => "body",
            AnchorBone::LeftArm => "left_arm",
            AnchorBone::RightArm => "right_arm",
        }
    }

    /// Pivote del ancla en pixeles del modelo (y hacia abajo).
    pub fn pivot(self) -> [f32; 3] {
        match self {
            AnchorBone::Head => [0.0, 0.0, 0.0],
            AnchorBone::Body => [0.0, 0.0, 0.0],
            AnchorBone::Waist => [0.0, 8.0, 0.0],
            AnchorBone::LeftArm => [5.0, 2.0, 0.0],
            AnchorBone::RightArm => [-5.0, 2.0, 0.0],
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(rename_all = "lowercase")]
pub enum AnimationKind {
    #[default]
    None,
    Flap,
    Bob,
    Sway,
    Orbit,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct CosmeticEntry {
    pub id: String,
    pub name: String,
    pub slot: CosmeticSlot,
    pub anchor_bone: AnchorBone,
    #[serde(default)]
    pub model_path: String,
    pub texture_path: String,
    #[serde(default)]
    pub animation: AnimationKind,
}

#[derive(Deserialize)]
struct CosmeticsFile {
    cosmetics: Vec<CosmeticEntry>,
}

/// Cosmético ya compilado: malla estatica unica, textura, anclaje y animacion.
#[derive(Clone, Debug)]
pub struct CompiledCosmetic {
    pub entry: CosmeticEntry,
    pub texture: Texture,
    /// Arbol de huesos (None solo para Aura, que no tiene malla).
    pub root: Option<Part>,
    /// Un unico VertexBuffer + IndexBuffer estatico (reposo) por cosmetico.
    pub mesh: StaticMesh,
    /// Desfase por id para que varios jugadores no animen sincronizados.
    pub phase: f32,
}

impl CompiledCosmetic {
    pub fn id(&self) -> &str {
        &self.entry.id
    }

    pub fn has_mesh(&self) -> bool {
        self.root.is_some() && !self.mesh.vertices.is_empty()
    }

    /// Poses por hueso en el tick `ticks` (20 ticks/s) segun la animacion del catalogo.
    pub fn animate(&self, ticks: f32) -> Vec<(String, Pose)> {
        let Some(root) = &self.root else {
            return Vec::new();
        };
        let turns = ticks / 40.0 + self.phase;
        let wave = (turns * std::f32::consts::TAU).sin();
        let mut out = Vec::new();
        match self.entry.animation {
            AnimationKind::None | AnimationKind::Orbit => {}
            AnimationKind::Flap => {
                for part in &root.children {
                    let rest = part.pose;
                    let sign = if part.name.to_ascii_lowercase().contains("right") {
                        -1.0
                    } else {
                        1.0
                    };
                    let mut pose = rest;
                    // Aleteo simétrico: las puntas suben y bajan alrededor del pivote del hueso.
                    pose[5] += sign * 0.42 * wave;
                    out.push((part.name.clone(), pose));
                }
            }
            AnimationKind::Bob => {
                if let Some(part) = root.children.first() {
                    let mut pose = part.pose;
                    pose[1] += 0.45 * wave;
                    out.push((part.name.clone(), pose));
                }
            }
            AnimationKind::Sway => {
                for part in &root.children {
                    let mut pose = part.pose;
                    pose[3] += 0.14 * wave;
                    out.push((part.name.clone(), pose));
                }
            }
        }
        out
    }

    /// Resultado por hueso en una animacion (alias de `animate`).
    pub fn poses_at(&self, ticks: f32) -> Vec<(String, Pose)> {
        self.animate(ticks)
    }
}

#[derive(Clone, Debug, Default)]
pub struct CosmeticsCatalog {
    items: Vec<CompiledCosmetic>,
}

impl CosmeticsCatalog {
    pub fn embedded() -> Result<Self, String> {
        Self::from_catalog_json(embedded_text("cosmetics.json")?, |path| embedded_bytes(path))
    }

    pub fn from_dir(dir: &Path) -> Result<Self, String> {
        let json = std::fs::read_to_string(dir.join("cosmetics.json"))
            .map_err(|e| format!("{}: {e}", dir.join("cosmetics.json").display()))?;
        Self::from_catalog_json(&json, |path| std::fs::read(dir.join(path)).map_err(|e| format!("{path}: {e}")))
    }

    /// Carga el catalogo; `read` devuelve los bytes del archivo indicado (modelo o textura).
    pub fn from_catalog_json(json: &str, mut read: impl FnMut(&str) -> Result<Vec<u8>, String>) -> Result<Self, String> {
        let file: CosmeticsFile = serde_json::from_str(json).map_err(|e| format!("cosmetics.json: {e}"))?;
        let mut items = Vec::with_capacity(file.cosmetics.len());
        let mut seen = std::collections::HashSet::new();
        for entry in file.cosmetics {
            if entry.id.is_empty() || !seen.insert(entry.id.clone()) {
                return Err(format!("id de cosmetico vacio o repetido: {:?}", entry.id));
            }
            let (tex, _) = decode_texture(&read(&entry.texture_path)?).map_err(|e| format!("{}: {e}", entry.texture_path))?;
            let (root, mesh) = if entry.slot == CosmeticSlot::Aura {
                (None, StaticMesh::default())
            } else {
                if entry.model_path.is_empty() {
                    return Err(format!("{}: falta model_path", entry.id));
                }
                let model = parse_geo(&read(&entry.model_path)?).map_err(|e| format!("{}: {e}", entry.model_path))?;
                compile_geo(model)
            };
            let phase = (fnv1a(entry.id.as_bytes()) % 1000) as f32 / 1000.0;
            items.push(CompiledCosmetic { entry, texture: tex, root, mesh, phase });
        }
        Ok(Self { items })
    }

    pub fn items(&self) -> &[CompiledCosmetic] {
        &self.items
    }

    pub fn get(&self, id: &str) -> Option<&CompiledCosmetic> {
        self.items.iter().find(|c| c.entry.id == id)
    }

    pub fn by_slot(&self, slot: CosmeticSlot) -> impl Iterator<Item = &CompiledCosmetic> {
        self.items.iter().filter(move |c| c.entry.slot == slot)
    }
}

fn compile_geo(model: GeoModel) -> (Option<Part>, StaticMesh) {
    let mesh = model.static_mesh();
    (Some(model.root), mesh)
}

fn fnv1a(bytes: &[u8]) -> u32 {
    let mut h = 2_166_136_261u32;
    for &b in bytes {
        h ^= u32::from(b);
        h = h.wrapping_mul(16_777_619);
    }
    h
}

/// Decodifica una textura PNG de cosmetico (hasta 64x64, como el formato de items).
pub fn decode_texture(bytes: &[u8]) -> Result<(Texture, u32), String> {
    let (w, h, rgba) = crate::skin_compositor::decode_png_rgba(bytes)?;
    if w == 0 || h == 0 || w > 64 || h > 64 {
        return Err(format!("textura {w}x{h}: maximo 64x64"));
    }
    let model = if w == 64 && h == 32 { crate::skin_compositor::normalize_skin_png(bytes)? } else { rgba };
    Ok((Texture { width: w, height: h, rgba: model }, w))
}

// ------------------------------------------------------------------ ejemplos procedurales

#[cfg(test)]
fn tex_for_test() -> Texture {
    Texture { width: 64, height: 64, rgba: vec![220; 64 * 64 * 4] }
}

/// Corona procedural de cubos (sin archivos externos): 4 bandas + 3 picos, anclada a Head.
pub fn procedural_crown(texture: &Texture) -> CompiledCosmetic {
    let boxes_ = [
        ([-4.6, -10.2, -4.8], [9.2, 2.4, 0.8], [0.0, 0.0]),
        ([-4.6, -10.2, 4.0], [9.2, 2.4, 0.8], [0.0, 6.0]),
        ([-4.8, -10.2, -4.0], [0.8, 2.4, 8.0], [22.0, 0.0]),
        ([4.0, -10.2, -4.0], [0.8, 2.4, 8.0], [22.0, 6.0]),
        ([-1.0, -13.0, -4.2], [2.0, 3.2, 0.8], [0.0, 12.0]),
        ([-4.4, -12.2, -4.2], [1.6, 2.2, 0.8], [10.0, 12.0]),
        ([2.8, -12.2, -4.2], [1.6, 2.2, 0.8], [18.0, 12.0]),
    ];
    let faces = boxes_into_faces(&boxes_, [0.0; 3], texture);
    let root = Part {
        name: "cosmetic".into(),
        pose: [0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0],
        faces: Vec::new(),
        children: vec![Part { name: "crown".into(), pose: [0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0], faces, children: Vec::new() }],
    };
    let mesh = StaticMesh::from_parts(&root);
    CompiledCosmetic {
        entry: CosmeticEntry {
            id: "example_crown".into(),
            name: "Corona de ejemplo".into(),
            slot: CosmeticSlot::Headwear3D,
            anchor_bone: AnchorBone::Head,
            model_path: String::new(),
            texture_path: String::new(),
            animation: AnimationKind::Bob,
        },
        texture: texture.clone(),
        root: Some(root),
        mesh,
        phase: 0.0,
    }
}

/// Alas procedurales de cubos (sin archivos externos): dos huesos con pivote para el aleteo,
/// ancladas a Body.
pub fn procedural_wings(texture: &Texture) -> CompiledCosmetic {
    let left = [
        ([1.0, -1.0, 2.2], [5.0, 5.0, 0.7], [0.0, 0.0]),
        ([5.0, -3.0, 2.3], [5.0, 4.0, 0.6], [14.0, 0.0]),
        ([9.0, -3.0, 2.4], [3.0, 3.0, 0.5], [26.0, 0.0]),
    ];
    let right = [
        ([-6.0, -1.0, 2.2], [5.0, 5.0, 0.7], [0.0, 0.0]),
        ([-10.0, -3.0, 2.3], [5.0, 4.0, 0.6], [14.0, 0.0]),
        ([-13.0, -3.0, 2.4], [3.0, 3.0, 0.5], [26.0, 0.0]),
    ];
    let lp = [1.0, 1.0, 2.2];
    let rp = [-1.0, 1.0, 2.2];
    let root = Part {
        name: "cosmetic".into(),
        pose: [0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0],
        faces: Vec::new(),
        children: vec![
            Part {
                name: "wing_left".into(),
                pose: [lp[0], lp[1], lp[2], 0.0, 0.0, 0.0, 1.0, 1.0, 1.0],
                faces: boxes_into_faces(&left, lp, texture),
                children: Vec::new(),
            },
            Part {
                name: "wing_right".into(),
                pose: [rp[0], rp[1], rp[2], 0.0, 0.0, 0.0, 1.0, 1.0, 1.0],
                faces: boxes_into_faces(&right, rp, texture),
                children: Vec::new(),
            },
        ],
    };
    let mesh = StaticMesh::from_parts(&root);
    CompiledCosmetic {
        entry: CosmeticEntry {
            id: "example_wings".into(),
            name: "Alas de ejemplo".into(),
            slot: CosmeticSlot::Wings,
            anchor_bone: AnchorBone::Body,
            model_path: String::new(),
            texture_path: String::new(),
            animation: AnimationKind::Flap,
        },
        texture: texture.clone(),
        root: Some(root),
        mesh,
        phase: 0.0,
    }
}

fn boxes_into_faces(boxes_: &[([f32; 3], [f32; 3], [f32; 2])], pivot: [f32; 3], texture: &Texture) -> Vec<Face> {
    let tex = [texture.width as f32, texture.height as f32];
    let mut out = Vec::new();
    for &(origin, size, uv) in boxes_ {
        for mut face in cube_faces(origin, size, uv, 0.0, false, tex) {
            for v in &mut face.vertices {
                v[0] -= pivot[0];
                v[1] -= pivot[1];
                v[2] -= pivot[2];
            }
            out.push(face);
        }
    }
    out
}

include!("cosmetics_embedded.rs");

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn embedded_catalog_compiles_crown_wings_cape_and_auras() {
        let cat = CosmeticsCatalog::embedded().unwrap();
        assert_eq!(cat.items().len(), 5);
        let crown = cat.get("crown").unwrap();
        assert_eq!(crown.entry.slot, CosmeticSlot::Headwear3D);
        assert_eq!(crown.entry.anchor_bone, AnchorBone::Head);
        assert!(crown.has_mesh());
        assert!(crown.mesh.vertices.len() >= 7 * 6 * 4);
        assert_eq!(crown.mesh.indices.len() / 3, crown.mesh.vertices.len() / 2);
        let (lo, hi) = crown.mesh.bounds().unwrap();
        assert!(lo[1] < -11.0 && hi[1] > -8.0, "corona sobre la cabeza: {lo:?} {hi:?}");
        let wings = cat.get("wings").unwrap();
        assert_eq!(wings.entry.animation, AnimationKind::Flap);
        assert!(wings.mesh.bounds().unwrap().1[0] > 9.0);
        assert!(wings.mesh.bounds().unwrap().0[0] < -9.0);
        assert!(cat.get("cape_royal").unwrap().has_mesh());
        let aura = cat.get("aura_gold").unwrap();
        assert_eq!(aura.entry.slot, CosmeticSlot::Aura);
        assert!(!aura.has_mesh());
        // Las texturas son 64x64 RGBA.
        assert_eq!(crown.texture.rgba.len(), 64 * 64 * 4);
        // Animacion de aleteo: las poses giran las alas en sentidos opuestos.
        let flap = wings.animate(10.0);
        assert_eq!(flap.len(), 2);
        assert!(flap[0].1[5] * flap[1].1[5] < 0.0);
        let rest = wings.animate(0.0);
        assert_eq!(rest.len(), 2);
        // La corona se balancea (bob) solo en traslacion.
        let bob = crown.animate(10.0);
        assert_eq!(bob.len(), 1);
        assert!(bob[0].1[1].abs() <= 0.45 + 1e-5 && (bob[0].1[1] - crown.root.as_ref().unwrap().children[0].pose[1]).abs() > 1e-4);
    }

    #[test]
    fn procedural_examples_need_no_assets() {
        let tex = tex_for_test();
        let crown = procedural_crown(&tex);
        let wings = procedural_wings(&tex);
        assert!(crown.has_mesh() && crown.mesh.triangle_count() == 7 * 12);
        assert!(wings.has_mesh() && wings.mesh.triangle_count() == 6 * 12);
        assert_eq!(crown.entry.anchor_bone, AnchorBone::Head);
        assert_eq!(wings.entry.anchor_bone, AnchorBone::Body);
        // Aleteo opuesto
        let poses = wings.animate(10.0);
        assert!(poses[0].1[5] * poses[1].1[5] < 0.0);
        // La malla estatica se hornea una vez con la pose de los huesos (pivotes de las alas).
        assert!(wings.mesh.bounds().unwrap().1[0] > 8.0);
    }

    #[test]
    fn rejects_bad_catalog() {
        let err = CosmeticsCatalog::from_catalog_json(
            r#"{"cosmetics":[{"id":"x","name":"X","slot":"Wings","anchor_bone":"Body","model_path":"m","texture_path":"t","animation":"flap"}]}"#,
            |_| Err("no".into()),
        );
        assert!(err.is_err());
        let err = CosmeticsCatalog::from_catalog_json(r#"{"cosmetics":[]}"#, |_| Ok(vec![])).unwrap();
        assert!(err.items().is_empty());
    }
}
