// Activos embebidos de cosmeticos (offline).
const EMBEDDED_COSMETICS: &[(&str, &[u8])] = &[
    ("aura_frost.png", include_bytes!("../assets/cosmetics/aura_frost.png")),
    ("aura_gold.png", include_bytes!("../assets/cosmetics/aura_gold.png")),
    ("cape_royal.geo.json", include_bytes!("../assets/cosmetics/cape_royal.geo.json")),
    ("cape_royal.png", include_bytes!("../assets/cosmetics/cape_royal.png")),
    ("cosmetics.json", include_bytes!("../assets/cosmetics/cosmetics.json")),
    ("crown.geo.json", include_bytes!("../assets/cosmetics/crown.geo.json")),
    ("crown.png", include_bytes!("../assets/cosmetics/crown.png")),
    ("wings.geo.json", include_bytes!("../assets/cosmetics/wings.geo.json")),
    ("wings.png", include_bytes!("../assets/cosmetics/wings.png")),
];

fn embedded_bytes(path: &str) -> Result<Vec<u8>, String> {
    EMBEDDED_COSMETICS
        .iter()
        .find(|(name, _)| *name == path)
        .map(|(_, bytes)| bytes.to_vec())
        .ok_or_else(|| format!("activo de cosmeticos no embebido: {path}"))
}

fn embedded_text(path: &str) -> Result<&'static str, String> {
    EMBEDDED_COSMETICS
        .iter()
        .find(|(name, _)| *name == path)
        .and_then(|(_, bytes)| std::str::from_utf8(bytes).ok())
        .ok_or_else(|| format!("activo de cosmeticos no embebido: {path}"))
}
