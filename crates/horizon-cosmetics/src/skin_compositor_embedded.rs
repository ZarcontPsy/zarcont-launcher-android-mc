// Generado por work/hand: activos embebidos del armario (offline).
const EMBEDDED_WARDROBE: &[(&str, &[u8])] = &[
    ("acc_belt.png", include_bytes!("../assets/wardrobe/acc_belt.png")),
    ("acc_gloves.png", include_bytes!("../assets/wardrobe/acc_gloves.png")),
    ("acc_scarf.png", include_bytes!("../assets/wardrobe/acc_scarf.png")),
    ("base_classic.png", include_bytes!("../assets/wardrobe/base_classic.png")),
    ("base_slim.png", include_bytes!("../assets/wardrobe/base_slim.png")),
    ("headwear_cap.png", include_bytes!("../assets/wardrobe/headwear_cap.png")),
    ("headwear_flowercrown.png", include_bytes!("../assets/wardrobe/headwear_flowercrown.png")),
    ("headwear_hood.png", include_bytes!("../assets/wardrobe/headwear_hood.png")),
    ("shoes_boots.png", include_bytes!("../assets/wardrobe/shoes_boots.png")),
    ("shoes_sneakers.png", include_bytes!("../assets/wardrobe/shoes_sneakers.png")),
    ("top_hoodie.png", include_bytes!("../assets/wardrobe/top_hoodie.png")),
    ("top_tunic.png", include_bytes!("../assets/wardrobe/top_tunic.png")),
    ("trousers_cargo.png", include_bytes!("../assets/wardrobe/trousers_cargo.png")),
    ("trousers_denim.png", include_bytes!("../assets/wardrobe/trousers_denim.png")),
    ("wardrobe.json", include_bytes!("../assets/wardrobe/wardrobe.json")),
];

fn embedded_bytes(path: &str) -> Result<Vec<u8>, String> {
    EMBEDDED_WARDROBE
        .iter()
        .find(|(name, _)| *name == path)
        .map(|(_, bytes)| bytes.to_vec())
        .ok_or_else(|| format!("activo de armario no embebido: {path}"))
}

fn embedded_text(path: &str) -> Result<&'static str, String> {
    EMBEDDED_WARDROBE
        .iter()
        .find(|(name, _)| *name == path)
        .and_then(|(_, bytes)| std::str::from_utf8(bytes).ok())
        .ok_or_else(|| format!("activo de armario no embebido: {path}"))
}
