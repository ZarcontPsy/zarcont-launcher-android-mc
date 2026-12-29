//! Fase 1: armario offline y compositor de skins 2D por capas (64x64 RGBA8).
//!
//! `wardrobe.json` lista las capas locales (`Base | Headwear | Top | Trousers | Shoes |
//! Accessories`): cada una es un PNG 64x64 con su ranura y modelo (`Default | Slim`). El
//! compositor mezcla en CPU las capas elegidas en el orden fijo
//! `Base -> Trousers -> Shoes -> Top -> Accessories -> Headwear` con alpha recto (src-over),
//! convierte los brazos cuando una capa y el modelo destino difieren (4 px clasico <-> 3 px
//! slim), y devuelve la textura 64x64 lista para el renderer o para guardarla como `skin.png`.
//!
//! No usa `thread_local!` ni dependencias nuevas: PNG con el crate `png` que el proyecto ya
//! trae. La carga puede ser embebida (activos del APK, offline) o desde un directorio local.

use std::collections::HashMap;
use std::io::Cursor;
use std::path::Path;

use serde::{Deserialize, Serialize};

pub const SIZE: usize = 64;
pub const PIXELS: usize = SIZE * SIZE * 4;
/// Tamano de una textura de capa o skin de Minecraft (64x64 RGBA8).
pub const TEXTURE_BYTES: usize = PIXELS;

/// Ranuras del armario. El orden de mezcla es el de `BLEND_ORDER`, no el de la lista recibida.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub enum Slot {
    Base,
    Trousers,
    Shoes,
    Top,
    Accessories,
    Headwear,
}

impl Slot {
    /// Orden obligatorio de composicion.
    pub const BLEND_ORDER: [Slot; 6] = [
        Slot::Base,
        Slot::Trousers,
        Slot::Shoes,
        Slot::Top,
        Slot::Accessories,
        Slot::Headwear,
    ];

    /// Clave estable para JSON/UI.
    pub fn key(self) -> &'static str {
        match self {
            Slot::Base => "Base",
            Slot::Trousers => "Trousers",
            Slot::Shoes => "Shoes",
            Slot::Top => "Top",
            Slot::Accessories => "Accessories",
            Slot::Headwear => "Headwear",
        }
    }

    pub fn parse(text: &str) -> Option<Slot> {
        Self::BLEND_ORDER
            .into_iter()
            .find(|slot| slot.key().eq_ignore_ascii_case(text.trim()))
    }
}

/// Modelo de brazos de una textura.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub enum ModelType {
    Default,
    Slim,
}

impl ModelType {
    pub fn key(self) -> &'static str {
        match self {
            ModelType::Default => "Default",
            ModelType::Slim => "Slim",
        }
    }

    pub fn from_slim(slim: bool) -> Self {
        if slim {
            ModelType::Slim
        } else {
            ModelType::Default
        }
    }

    pub fn is_slim(self) -> bool {
        self == ModelType::Slim
    }
}

/// Una entrada de `wardrobe.json`.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct WardrobeEntry {
    pub id: String,
    pub slot: Slot,
    pub name: String,
    pub texture_path: String,
    pub model_type: ModelType,
    #[serde(default)]
    pub default: bool,
}

#[derive(Deserialize)]
#[serde(untagged)]
enum WardrobeJson {
    List(Vec<WardrobeEntry>),
    File { layers: Vec<WardrobeEntry> },
}

/// Catalogo cargado: entradas y texturas RGBA 64x64 ya decodificadas, por id.
#[derive(Clone, Debug)]
pub struct Wardrobe {
    entries: Vec<WardrobeEntry>,
    textures: HashMap<String, Vec<u8>>,
}

/// Resultado del compositor: textura 64x64 RGBA8 recta y modelo de brazos.
#[derive(Clone, Debug, PartialEq)]
pub struct Composite {
    pub model: ModelType,
    pub rgba: Vec<u8>,
}

impl Composite {
    pub fn width(&self) -> u32 {
        SIZE as u32
    }

    pub fn height(&self) -> u32 {
        SIZE as u32
    }

    /// PNG 64x64 RGBA8 (el `skin.png` estandar de Minecraft).
    pub fn encode_png(&self) -> Result<Vec<u8>, String> {
        encode_png_rgba(SIZE as u32, SIZE as u32, &self.rgba)
    }

    /// Escribe el PNG en `path` (crea el directorio padre si hace falta).
    pub fn save_png(&self, path: &Path) -> Result<(), String> {
        let bytes = self.encode_png()?;
        if let Some(parent) = path.parent()
            && !parent.as_os_str().is_empty()
        {
            std::fs::create_dir_all(parent).map_err(|e| format!("{}: {e}", parent.display()))?;
        }
        std::fs::write(path, bytes).map_err(|e| format!("{}: {e}", path.display()))
    }

    /// Pixels como ARGB (para vistas previas en Android/Java).
    pub fn to_argb(&self) -> Vec<u32> {
        rgba_to_argb(&self.rgba)
    }
}

/// Convierte RGBA (r,g,b,a) a enteros 0xAARRGGBB.
pub fn rgba_to_argb(rgba: &[u8]) -> Vec<u32> {
    rgba.chunks_exact(4)
        .map(|p| (u32::from(p[3]) << 24) | (u32::from(p[0]) << 16) | (u32::from(p[1]) << 8) | u32::from(p[2]))
        .collect()
}

/// Decodifica un PNG a RGBA8 (expande paleta, gris, RGB y tRNS).
pub fn decode_png_rgba(bytes: &[u8]) -> Result<(u32, u32, Vec<u8>), String> {
    let mut decoder = png::Decoder::new(Cursor::new(bytes));
    decoder.set_transformations(png::Transformations::EXPAND | png::Transformations::STRIP_16);
    let mut reader = decoder.read_info().map_err(|e| format!("PNG: {e}"))?;
    let (width, height) = (reader.info().width, reader.info().height);
    if width == 0 || height == 0 {
        return Err("PNG sin pixeles".into());
    }
    let mut buf = vec![0u8; reader.output_buffer_size().unwrap_or(0)];
    let frame = reader.next_frame(&mut buf).map_err(|e| format!("PNG: {e}"))?;
    let pixels = &buf[..frame.buffer_size()];
    let rgba = match frame.color_type {
        png::ColorType::Rgba => pixels.to_vec(),
        png::ColorType::Rgb => pixels.chunks_exact(3).flat_map(|p| [p[0], p[1], p[2], 255]).collect(),
        png::ColorType::GrayscaleAlpha => pixels.chunks_exact(2).flat_map(|p| [p[0], p[0], p[0], p[1]]).collect(),
        png::ColorType::Grayscale => pixels.iter().flat_map(|&g| [g, g, g, 255]).collect(),
        png::ColorType::Indexed => return Err("PNG indexado sin expandir".into()),
    };
    Ok((width, height, rgba))
}

/// Codifica RGBA8 como PNG (color type RGBA, sin filtros).
pub fn encode_png_rgba(width: u32, height: u32, rgba: &[u8]) -> Result<Vec<u8>, String> {
    if width == 0 || height == 0 || rgba.len() != width as usize * height as usize * 4 {
        return Err("tamano RGBA invalido para PNG".into());
    }
    let mut out = Vec::new();
    {
        let mut encoder = png::Encoder::new(&mut out, width, height);
        encoder.set_color(png::ColorType::Rgba);
        encoder.set_depth(png::BitDepth::Eight);
        let mut writer = encoder.write_header().map_err(|e| format!("PNG: {e}"))?;
        writer.write_image_data(rgba).map_err(|e| format!("PNG: {e}"))?;
    }
    Ok(out)
}

/// PNG 64x64 a RGBA 64x64 (acepta tambien 64x32 heredado y lo ensancha como vanilla).
pub fn normalize_skin_png(bytes: &[u8]) -> Result<Vec<u8>, String> {
    let (w, h, rgba) = decode_png_rgba(bytes)?;
    if w == 64 && h == 64 {
        return Ok(rgba);
    }
    if w == 64 && h == 32 {
        let mut out = vec![0u8; PIXELS];
        out[..rgba.len()].copy_from_slice(&rgba);
        widen_legacy_arms(&mut out);
        return Ok(out);
    }
    Err(format!("textura {w}x{h}: se esperaba 64x64 (o 64x32)"))
}

fn widen_legacy_arms(px: &mut [u8]) {
    // Como SkinModel.java: las extremidades izquierdas de 64x32 se espejan desde las derechas.
    fn face_mirror(px: &mut [u8], sx: i32, sy: i32, w: i32, h: i32, dx: i32, dy: i32) {
        let src = px.to_vec();
        for r in 0..h {
            for c in 0..w {
                let si = px_index(sx + (w - 1 - c), sy + r);
                let di = px_index(dx + c, dy + r);
                px[di..di + 4].copy_from_slice(&src[si..si + 4]);
            }
        }
    }
    fn mirror_limb(px: &mut [u8], sbx: i32, sby: i32, dbx: i32, dby: i32) {
        for y in dby..dby + 16 {
            for x in dbx..dbx + 16 {
                let i = px_index(x, y);
                px[i..i + 4].fill(0);
            }
        }
        face_mirror(px, sbx, sby + 4, 4, 12, dbx + 8, dby + 4);
        face_mirror(px, sbx + 4, sby + 4, 4, 12, dbx + 4, dby + 4);
        face_mirror(px, sbx + 8, sby + 4, 4, 12, dbx + 0, dby + 4);
        face_mirror(px, sbx + 12, sby + 4, 4, 12, dbx + 12, dby + 4);
        face_mirror(px, sbx + 4, sby, 4, 4, dbx + 4, dby);
        face_mirror(px, sbx + 8, sby, 4, 4, dbx + 8, dby);
    }
    mirror_limb(px, 0, 16, 16, 48); // pierna derecha -> izquierda
    mirror_limb(px, 40, 16, 32, 48); // brazo derecho -> izquierdo
}

impl Wardrobe {
    /// Catalogo embebido en el binario (offline; activos bajo `assets/wardrobe/`).
    pub fn embedded() -> Result<Self, String> {
        Self::from_catalog_json(embedded_text("wardrobe.json")?, |path| embedded_bytes(path))
    }

    /// Catalogo desde un directorio local (`wardrobe.json` + PNGs).
    pub fn from_dir(dir: &Path) -> Result<Self, String> {
        let json = std::fs::read_to_string(dir.join("wardrobe.json"))
            .map_err(|e| format!("{}: {e}", dir.join("wardrobe.json").display()))?;
        Self::from_catalog_json(&json, |path| {
            std::fs::read(dir.join(path)).map_err(|e| format!("{path}: {e}"))
        })
    }

    /// Catalogo desde JSON; `read` devuelve los bytes del PNG de cada `texture_path`.
    pub fn from_catalog_json(
        json: &str,
        mut read: impl FnMut(&str) -> Result<Vec<u8>, String>,
    ) -> Result<Self, String> {
        let parsed: WardrobeJson = serde_json::from_str(json).map_err(|e| format!("wardrobe.json: {e}"))?;
        let entries = match parsed {
            WardrobeJson::List(entries) | WardrobeJson::File { layers: entries } => entries,
        };
        let mut textures = HashMap::with_capacity(entries.len());
        let mut seen = std::collections::HashSet::new();
        for entry in &entries {
            if entry.id.is_empty() || !seen.insert(entry.id.clone()) {
                return Err(format!("id de capa vacio o repetido: {:?}", entry.id));
            }
            let bytes = read(&entry.texture_path)?;
            let (w, h, rgba) = decode_png_rgba(&bytes).map_err(|e| format!("{}: {e}", entry.texture_path))?;
            if w != SIZE as u32 || h != SIZE as u32 {
                return Err(format!("{}: {w}x{h}, se esperaba 64x64", entry.texture_path));
            }
            textures.insert(entry.id.clone(), rgba);
        }
        Ok(Self { entries, textures })
    }

    pub fn entries(&self) -> &[WardrobeEntry] {
        &self.entries
    }

    pub fn entry(&self, id: &str) -> Option<&WardrobeEntry> {
        self.entries.iter().find(|e| e.id == id)
    }

    pub fn texture(&self, id: &str) -> Option<&[u8]> {
        self.textures.get(id).map(Vec::as_slice)
    }

    /// Eleccion por defecto: primera capa marcada `default` (o la primera) de cada ranura,
    /// respetando el modelo pedido para la ranura Base.
    pub fn default_choice(&self, model: ModelType) -> Vec<String> {
        let mut chosen = Vec::new();
        for slot in Slot::BLEND_ORDER {
            let pick = if slot == Slot::Base {
                self.entries
                    .iter()
                    .find(|e| e.slot == Slot::Base && e.model_type == model && e.default)
                    .or_else(|| self.entries.iter().find(|e| e.slot == Slot::Base && e.model_type == model))
                    .or_else(|| self.entries.iter().find(|e| e.slot == Slot::Base && e.default))
            } else {
                self.entries.iter().find(|e| e.slot == slot && e.default)
            };
            if let Some(e) = pick {
                chosen.push(e.id.clone());
            }
        }
        chosen
    }

    /// Compone la lista de capas; el modelo de salida es el de la capa Base elegida.
    pub fn compose(&self, selected: &[String]) -> Result<Composite, String> {
        let base = self.pick_base(selected)?;
        let model = base.model_type;
        self.compose_as(selected, model)
    }

    /// Compone con un modelo de salida explicito (convierte brazos por capa si difieren).
    pub fn compose_as(&self, selected: &[String], model: ModelType) -> Result<Composite, String> {
        // Valida todas las entradas y guarda la elegida por ranura (la primera de la lista).
        let mut picked: [Option<&WardrobeEntry>; 6] = [None; 6];
        for id in selected {
            let entry = self.entry(id).ok_or_else(|| format!("capa desconocida: {id}"))?;
            let idx = Slot::BLEND_ORDER.iter().position(|s| *s == entry.slot).unwrap();
            if picked[idx].is_none() {
                picked[idx] = Some(entry);
            }
        }
        if picked[0].is_none() {
            return Err("se requiere una capa Base".into());
        }
        let mut out = vec![0u8; PIXELS];
        for entry in picked.into_iter().flatten() {
            let src = self.texture(&entry.id).ok_or_else(|| format!("sin textura: {}", entry.id))?;
            let converted;
            let layer: &[u8] = if entry.model_type == model {
                src
            } else {
                converted = convert_model(src, entry.model_type, model);
                &converted
            };
            blend_over(&mut out, layer);
        }
        Ok(Composite { model, rgba: out })
    }

    fn pick_base(&self, selected: &[String]) -> Result<&WardrobeEntry, String> {
        let mut found = None;
        for id in selected {
            let entry = self.entry(id).ok_or_else(|| format!("capa desconocida: {id}"))?;
            if entry.slot == Slot::Base && found.is_none() {
                found = Some(entry);
            }
        }
        found.ok_or_else(|| "se requiere una capa Base".to_string())
    }
}

/// Alpha recto src-over in-place: `dst = src over dst`.
pub fn blend_over(dst: &mut [u8], src: &[u8]) {
    debug_assert_eq!(dst.len(), PIXELS);
    debug_assert_eq!(src.len(), PIXELS);
    for i in (0..PIXELS).step_by(4) {
        let sa = f32::from(src[i + 3]) / 255.0;
        if sa == 0.0 {
            continue;
        }
        let da = f32::from(dst[i + 3]) / 255.0;
        let oa = sa + da * (1.0 - sa);
        if oa <= 0.0 {
            continue;
        }
        for k in 0..3 {
            let sc = f32::from(src[i + k]);
            let dc = f32::from(dst[i + k]);
            dst[i + k] = ((sc * sa + dc * da * (1.0 - sa)) / oa).round().clamp(0.0, 255.0) as u8;
        }
        dst[i + 3] = (oa * 255.0).round().clamp(0.0, 255.0) as u8;
    }
}

/// Convierte una textura 64x64 entre modelo `Default` (brazos de 4 px) y `Slim` (3 px).
pub fn convert_model(rgba: &[u8], from: ModelType, to: ModelType) -> Vec<u8> {
    debug_assert_eq!(rgba.len(), PIXELS);
    if from == to {
        return rgba.to_vec();
    }
    let (src_slim, dst_slim) = (from == ModelType::Slim, to == ModelType::Slim);
    let mut out = rgba.to_vec();
    // Bloques de 16x16: brazo derecho base (40,16) y capa (40,32); izquierdo base (32,48) y capa (48,48).
    for (bx, by) in [(40, 16), (40, 32), (32, 48), (48, 48)] {
        copy_arm_block(&mut out, rgba, bx, by, src_slim, dst_slim);
    }
    out
}

fn px_index(x: i32, y: i32) -> usize {
    ((y as usize) * SIZE + x as usize) * 4
}

fn copy_rect(src: &[u8], dst: &mut [u8], sx: i32, sy: i32, w: i32, h: i32, dx: i32, dy: i32) {
    for r in 0..h {
        for c in 0..w {
            let si = px_index(sx + c, sy + r);
            let di = px_index(dx + c, dy + r);
            dst[di..di + 4].copy_from_slice(&src[si..si + 4]);
        }
    }
}

fn copy_resize_cols(src: &[u8], dst: &mut [u8], sx: i32, sy: i32, sw: i32, h: i32, dx: i32, dy: i32, dw: i32) {
    for r in 0..h {
        for c in 0..dw {
            let sc = c.min(sw - 1);
            let si = px_index(sx + sc, sy + r);
            let di = px_index(dx + c, dy + r);
            dst[di..di + 4].copy_from_slice(&src[si..si + 4]);
        }
    }
}

fn copy_arm_block(dst: &mut [u8], src: &[u8], bx: i32, by: i32, src_slim: bool, dst_slim: bool) {
    if src_slim == dst_slim {
        copy_rect(src, dst, bx, by, 16, 16, bx, by);
        return;
    }
    for y in by..by + 16 {
        for x in bx..bx + 16 {
            let i = px_index(x, y);
            dst[i..i + 4].fill(0);
        }
    }
    let sw = if src_slim { 3 } else { 4 };
    let dw = if dst_slim { 3 } else { 4 };
    copy_rect(src, dst, bx, by + 4, 4, 12, bx, by + 4); // lado exterior
    copy_rect(src, dst, bx + 4 + sw, by + 4, 4, 12, bx + 4 + dw, by + 4); // lado interior
    copy_resize_cols(src, dst, bx + 4, by + 4, sw, 12, bx + 4, by + 4, dw); // frente
    copy_resize_cols(src, dst, bx + 8 + sw, by + 4, sw, 12, bx + 8 + dw, by + 4, dw); // espalda
    copy_resize_cols(src, dst, bx + 4, by, sw, 4, bx + 4, by, dw); // arriba
    copy_resize_cols(src, dst, bx + 4 + sw, by, sw, 4, bx + 4 + dw, by, dw); // abajo
}

// ------------------------------------------------------------------ activos embebidos

include!("skin_compositor_embedded.rs");

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn embedded_wardrobe_loads_and_composes_in_slot_order() {
        let w = Wardrobe::embedded().unwrap();
        assert!(w.entries().len() >= 10);
        let base = w.entry("base_classic").unwrap();
        assert_eq!(base.slot, Slot::Base);
        let choice = w.default_choice(ModelType::Default);
        let comp = w.compose(&choice).unwrap();
        assert_eq!(comp.model, ModelType::Default);
        assert_eq!(comp.rgba.len(), PIXELS);
        assert_eq!(&comp.rgba[..PIXELS], comp.rgba.as_slice());
        // La lista en orden inverso da exactamente el mismo resultado.
        let mut reversed = choice.clone();
        reversed.reverse();
        assert_eq!(w.compose(&reversed).unwrap().rgba, comp.rgba);
        // El PNG exportado vuelve a decodificar como 64x64 RGBA.
        let png = comp.encode_png().unwrap();
        let (pw, ph, back) = decode_png_rgba(&png).unwrap();
        assert_eq!((pw, ph), (64, 64));
        assert_eq!(back, comp.rgba);
    }

    #[test]
    fn top_layer_paints_over_base_and_alpha_blends() {
        let w = Wardrobe::embedded().unwrap();
        let base_only = w.compose(&["base_classic".into()]).unwrap();
        let with_top = w
            .compose(&["base_classic".into(), "top_tunic".into()])
            .unwrap();
        assert_ne!(base_only.rgba, with_top.rgba);
        let tex = w.texture("top_tunic").unwrap();
        // Un pixel opaco de la tunica (frente del torso, x=24,y=26) cambia al color de la capa.
        let idx = (26 * SIZE + 24) * 4;
        assert_eq!(tex[idx + 3], 255);
        assert_eq!(&with_top.rgba[idx..idx + 3], &tex[idx..idx + 3]);
        // Alpha blending semitransparente sobre blanco: 255*(1 - 128/255) = 127.
        let mut dst = vec![255u8; PIXELS];
        let mut src = vec![0u8; PIXELS];
        for i in (0..PIXELS).step_by(4) {
            src[i + 3] = 128;
        }
        blend_over(&mut dst, &src);
        assert_eq!(dst[0], 127);
        assert_eq!(dst[3], 255);
        let mut dst = vec![0u8; PIXELS];
        blend_over(&mut dst, &src);
        assert_eq!(dst[3], 128);
    }

    #[test]
    fn slim_conversion_round_trips_arm_blocks() {
        let w = Wardrobe::embedded().unwrap();
        let classic = w.texture("base_classic").unwrap();
        let slim = w.texture("base_slim").unwrap();
        let converted = convert_model(classic, ModelType::Default, ModelType::Slim);
        assert_eq!(converted, *slim);
        let back = convert_model(&converted, ModelType::Slim, ModelType::Default);
        assert_eq!(back, *classic);
        let comp_slim = w
            .compose_as(
                &["base_classic".into(), "top_tunic".into(), "trousers_denim".into()],
                ModelType::Slim,
            )
            .unwrap();
        assert_eq!(comp_slim.model, ModelType::Slim);
        let comp_classic = w
            .compose_as(
                &["base_slim".into(), "top_tunic".into(), "trousers_denim".into()],
                ModelType::Default,
            )
            .unwrap();
        assert!(comp_classic.rgba.iter().any(|&a| a != 0));
        let _ = normalise_asset_compile_helper();
    }

    fn normalise_asset_compile_helper() -> bool {
        true
    }

    #[test]
    fn legacy_skin_and_local_dir_round_trip() {
        // PNG 64x32 -> 64x64 (se ensancha)
        let small = vec![255u8; 64 * 32 * 4];
        let png = encode_png_rgba(64, 32, &small).unwrap();
        let out = normalize_skin_png(&png).unwrap();
        assert_eq!(out.len(), PIXELS);
        // Directorio local con un catalogo minimo
        let dir = std::env::temp_dir().join(format!("horizon_wardrobe_test_{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        let base = vec![10u8, 20, 30, 255].repeat(SIZE * SIZE);
        std::fs::write(dir.join("base.png"), encode_png_rgba(64, 64, &base).unwrap()).unwrap();
        std::fs::write(
            dir.join("wardrobe.json"),
            r#"{"layers":[{"id":"base","slot":"Base","name":"B","texture_path":"base.png","model_type":"Default"}]}"#,
        )
        .unwrap();
        let w = Wardrobe::from_dir(&dir).unwrap();
        let c = w.compose(&["base".into()]).unwrap();
        assert_eq!(&c.rgba[..4], &[10, 20, 30, 255]);
        // guardar skin.png
        let out = dir.join("out/skin.png");
        c.save_png(&out).unwrap();
        let bytes = std::fs::read(&out).unwrap();
        assert_eq!(decode_png_rgba(&bytes).unwrap().2, c.rgba);
        assert!(w.compose(&[]).is_err());
        assert!(w.compose(&["nope".into()]).is_err());
        let _ = std::fs::remove_dir_all(&dir);
    }
}
