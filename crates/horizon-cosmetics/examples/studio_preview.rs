//! Renderiza una vista previa del Vestidor (Rust puro) a PNG para inspeccion visual y pruebas.
//! Uso: cargo run -p horizon-cosmetics --example studio_preview -- salida.png [full|wings|walk|base] [skin.png]
use horizon_cosmetics::studio::{PreviewView, Studio};

fn main() {
    let mut args = std::env::args().skip(1);
    let out = args.next().unwrap_or_else(|| "studio_preview.png".into());
    let mode = args.next().unwrap_or_else(|| "full".into());
    let skin_out = args.next();
    let studio = Studio::embedded().expect("catalogo embebido");
    let mut sel = studio.default_selection();
    let mut walk = 0.0;
    match mode.as_str() {
        "full" => {
            sel.cosmetic_head = "crown".into();
            sel.cosmetic_wings = "wings".into();
            sel.cosmetic_cape = "cape_royal".into();
            sel.aura = "aura_gold".into();
        }
        "wings" => {
            sel.cosmetic_head = "crown".into();
            sel.cosmetic_wings = "wings".into();
            sel.aura = "aura_frost".into();
        }
        "walk" => {
            walk = 0.25;
            sel.cosmetic_head = "crown".into();
            sel.cosmetic_wings = "wings".into();
        }
        "slim" => {
            sel.slim = true;
            sel.top = "top_hoodie".into();
            sel.cosmetic_head = "crown".into();
            sel.cosmetic_wings = "wings".into();
            sel.aura = "aura_frost".into();
        }
        _ => {}
    }
    let view = PreviewView { yaw: 30.0, pitch: 10.0, zoom: 1.2, walk, time: 0.4 };
    let image = studio.render_preview(&sel, view, 480, 600).expect("vista previa");
    let mut rgba = Vec::with_capacity(image.argb.len() * 4);
    for p in &image.argb {
        rgba.extend_from_slice(&[(p >> 16) as u8, (p >> 8) as u8, *p as u8, (p >> 24) as u8]);
    }
    let png = horizon_cosmetics::skin_compositor::encode_png_rgba(image.width, image.height, &rgba).unwrap();
    std::fs::write(&out, png).unwrap();
    println!("preview {out} {}x{}", image.width, image.height);
    if let Some(skin) = skin_out {
        studio.save_skin(&sel, std::path::Path::new(&skin)).expect("skin.png");
        println!("skin {skin}");
    }
}
