//! Fase 3: auras ligeras de particulas orbitando el cuerpo del jugador.
//!
//! Presupuesto fijo: `MAX_PARTICLES_PER_PLAYER = 48` (44 en el perfil Android de gama
//! baja/media). Cada aura se instancia UNA vez en un lote preasignado (`AuraBatch`) con
//! atributos estaticos por particula (fase, radio, velocidad, tamano, semilla); la posicion y
//! el parpadeo de opacidad dependen SOLO de `time` (uniforme de shader en GPU; aqui se
//! evalua igual en CPU para la vista previa y las pruebas). El shader WGSL de instancing va
//! incluido en `AURA_WGSL`.

pub const MAX_PARTICLES_PER_PLAYER: usize = 48;
/// Presupuesto por jugador en Android de gama baja/media: por debajo de 48.
pub const ANDROID_PARTICLE_BUDGET: usize = 44;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum AuraOrbit {
    /// Orbita circular alrededor del cuerpo, con vaiven vertical.
    Circular,
    /// Orbitas esfericas aplanadas alrededor del torso.
    Spherical,
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct AuraStyle {
    pub id: &'static str,
    pub orbit: AuraOrbit,
    pub count: usize,
    pub radius: f32,
    pub height: f32,
    pub speed: f32,
    pub flicker: f32,
    pub size: f32,
}

impl AuraStyle {
    /// Estilos locales conocidos (`aura_gold`, `aura_frost`); `None` si el id no es de aura.
    pub fn for_id(aura_id: &str) -> Option<Self> {
        match aura_id {
            "aura_gold" => Some(Self {
                id: "aura_gold",
                orbit: AuraOrbit::Circular,
                count: 24,
                radius: 10.0,
                height: 3.2,
                speed: 1.5,
                flicker: 5.0,
                size: 2.4,
            }),
            "aura_frost" => Some(Self {
                id: "aura_frost",
                orbit: AuraOrbit::Spherical,
                count: 36,
                radius: 11.0,
                height: 7.0,
                speed: 1.0,
                flicker: 4.0,
                size: 2.2,
            }),
            _ if aura_id.starts_with("aura_") => Some(Self {
                id: "aura_custom",
                orbit: AuraOrbit::Spherical,
                count: 28,
                radius: 10.0,
                height: 6.0,
                speed: 1.1,
                flicker: 4.5,
                size: 2.3,
            }),
            _ => None,
        }
    }
}

/// Atributos estaticos por instancia (se suben una vez; no cambian con el tiempo).
#[repr(C)]
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct AuraInstance {
    /// Fase 0..1 (angulo inicial y desfase de parpadeo).
    pub phase: f32,
    /// Multiplicador de velocidad angular (0.7..1.3).
    pub speed: f32,
    /// Multiplicador de radio (0.75..1.05).
    pub radius: f32,
    /// Multiplicador de altura/vaiven (0.6..1.1).
    pub height: f32,
    /// Multiplicador de tamano (0.7..1.2).
    pub size: f32,
    /// Semilla 0..1 para variaciones deterministas.
    pub seed: f32,
}

/// Punto evaluado en `time` (pixeles de modelo, y hacia abajo, relativo al centro del torso).
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct AuraPoint {
    pub position: [f32; 3],
    pub size: f32,
    pub alpha: f32,
}

/// Lote preasignado de un aura: como maximo el presupuesto del perfil (<= 48).
#[derive(Clone, Debug)]
pub struct AuraBatch {
    pub style: AuraStyle,
    instances: Vec<AuraInstance>,
}

impl AuraBatch {
    pub fn new(aura_id: &str, android_low_end: bool) -> Option<Self> {
        let style = AuraStyle::for_id(aura_id)?;
        Some(Self::with_style(style, android_low_end))
    }

    pub fn with_style(style: AuraStyle, android_low_end: bool) -> Self {
        let budget = if android_low_end { ANDROID_PARTICLE_BUDGET } else { MAX_PARTICLES_PER_PLAYER };
        let count = style.count.min(budget).min(MAX_PARTICLES_PER_PLAYER);
        let mut instances = Vec::with_capacity(MAX_PARTICLES_PER_PLAYER);
        for i in 0..count {
            let k = i as u32;
            instances.push(AuraInstance {
                phase: hash01(k, 1),
                speed: 0.7 + 0.6 * hash01(k, 2),
                radius: 0.75 + 0.30 * hash01(k, 3),
                height: 0.6 + 0.5 * hash01(k, 4),
                size: 0.7 + 0.5 * hash01(k, 5),
                seed: hash01(k, 6),
            });
        }
        Self { style, instances }
    }

    pub fn count(&self) -> usize {
        self.instances.len()
    }

    pub fn instances(&self) -> &[AuraInstance] {
        &self.instances
    }

    /// Evalua todas las particulas en `time` segundos sin asignar memoria en `out` si ya tiene
    /// capacidad suficiente.
    pub fn write_points(&self, time: f32, out: &mut Vec<AuraPoint>) {
        out.clear();
        for (i, inst) in self.instances.iter().enumerate() {
            out.push(self.eval_at(i, inst, time));
        }
    }

    pub fn point(&self, index: usize, time: f32) -> Option<AuraPoint> {
        self.instances.get(index).map(|inst| self.eval_at(index, inst, time))
    }

    pub fn points(&self, time: f32) -> Vec<AuraPoint> {
        let mut out = Vec::with_capacity(self.instances.len());
        self.write_points(time, &mut out);
        out
    }

    fn eval_at(&self, index: usize, inst: &AuraInstance, time: f32) -> AuraPoint {
        let s = &self.style;
        let seed = index as f32 + inst.seed * 17.0;
        let (position, radius_k) = match s.orbit {
            AuraOrbit::Circular => {
                let angle = (inst.phase + time * s.speed * inst.speed * 0.11).rem_euclid(1.0) * std::f32::consts::TAU;
                let r = s.radius * inst.radius;
                let y = s.height * inst.height * (time * s.speed * 0.9 + inst.phase * std::f32::consts::TAU).sin();
                ([r * angle.cos(), y, r * angle.sin()], 1.0)
            }
            AuraOrbit::Spherical => {
                let az = (inst.phase + time * s.speed * inst.speed * 0.09).rem_euclid(1.0) * std::f32::consts::TAU;
                let el = (s.height / 12.0).clamp(0.3, 0.95) * (inst.phase * 2.3 + inst.seed * 5.0 + time * s.speed * inst.speed * 0.45).sin();
                let r = s.radius * inst.radius;
                let flat = r * el.cos();
                ([(flat * az.cos()) * 0.9, -r * el.sin() * 0.85, (flat * az.sin()) * 0.9], 1.0)
            }
        };
        let _ = radius_k;
        // Parpadeo determinista: solo depende de time y de la fase/semilla de la particula.
        let wave = (time * s.flicker + seed * 1.7).sin() * 0.5 + 0.5;
        let alpha = (0.30 + 0.70 * wave).clamp(0.0, 1.0);
        AuraPoint {
            position,
            size: s.size * inst.size,
            alpha,
        }
    }
}

fn hash01(k: u32, salt: u32) -> f32 {
    let mut x = k.wrapping_mul(0x9E37_79B9).wrapping_add(salt.wrapping_mul(0x85EB_CA6B));
    x ^= x >> 16;
    x = x.wrapping_mul(0x7FEB_352D);
    x ^= x >> 15;
    x = x.wrapping_mul(0x846C_A68B);
    x ^= x >> 16;
    (x & 0x00FF_FFFF) as f32 / 16_777_215.0
}

/// Shader WGSL de instancing para las auras: un solo uniforme `AuraUniforms` (con `time`) y
/// atributos por instancia; el vertex shader calcula orbita circular/esferica y parpadeo.
pub const AURA_WGSL: &str = r#"
struct AuraUniforms {
    time: f32,
    orbit_kind: f32,   // 0 = circular, 1 = esferica
    radius: f32,
    height: f32,
    speed: f32,
    flicker: f32,
    particle_size: f32,
    count: f32,
    right: vec3<f32>,
    _pad0: f32,
    up: vec3<f32>,
    _pad1: f32,
};

struct AuraInstanceIn {
    @location(0) phase: f32,
    @location(1) speed: f32,
    @location(2) radius: f32,
    @location(3) height: f32,
    @location(4) size: f32,
    @location(5) seed: f32,
};

struct AuraOut {
    @builtin(position) clip: vec4<f32>,
    @location(0) uv: vec2<f32>,
    @location(1) alpha: f32,
};

@group(0) @binding(0) var<uniform> aura: AuraUniforms;

@vertex
fn aura_vs(@builtin(vertex_index) vi: u32, inst: AuraInstanceIn) -> AuraOut {
    let tau = 6.2831853;
    let t = aura.time;
    var pos = vec3<f32>(0.0);
    if (aura.orbit_kind < 0.5) {
        let angle = fract(inst.phase + t * aura.speed * inst.speed * 0.11) * tau;
        let r = aura.radius * inst.radius;
        pos = vec3<f32>(r * cos(angle), aura.height * inst.height * sin(t * aura.speed * 0.9 + inst.phase * tau), r * sin(angle));
    } else {
        let az = fract(inst.phase + t * aura.speed * inst.speed * 0.09) * tau;
        let el = clamp(aura.height / 12.0, 0.3, 0.95) * sin(inst.phase * 2.3 + inst.seed * 5.0 + t * aura.speed * inst.speed * 0.45);
        let r = aura.radius * inst.radius;
        let flat = r * cos(el);
        pos = vec3<f32>(flat * cos(az) * 0.9, -r * sin(el) * 0.85, flat * sin(az) * 0.9);
    }
    // Quad de 4 vertices (-1..1) facturado al tamano de la particula.
    var q = vec2<f32>(-1.0, -1.0);
    if (vi == 1u) { q = vec2<f32>(1.0, -1.0); }
    if (vi == 2u) { q = vec2<f32>(1.0, 1.0); }
    if (vi == 3u) { q = vec2<f32>(-1.0, 1.0); }
    let size = aura.particle_size * inst.size / 16.0;
    let world = pos / 16.0 + aura.right * q.x * size + aura.up * q.y * size;
    let flick = sin(t * aura.flicker + (f32(inst.seed) * 17.0) * 1.7) * 0.5 + 0.5;
    var out: AuraOut;
    out.clip = vec4<f32>(world, 1.0);
    out.uv = q * vec2<f32>(1.0, -1.0) * 0.5 + vec2<f32>(0.5, 0.5);
    out.alpha = clamp(0.30 + 0.70 * flick, 0.0, 1.0);
    return out;
}
"#;

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn budget_stays_below_48_even_for_oversized_styles() {
        assert_eq!(MAX_PARTICLES_PER_PLAYER, 48);
        assert!(ANDROID_PARTICLE_BUDGET < 48);
        let huge = AuraStyle {
            id: "x",
            orbit: AuraOrbit::Spherical,
            count: 200,
            radius: 10.0,
            height: 6.0,
            speed: 1.0,
            flicker: 3.0,
            size: 2.0,
        };
        let desktop = AuraBatch::with_style(huge, false);
        let android = AuraBatch::with_style(huge, true);
        assert_eq!(desktop.count(), 48);
        assert_eq!(android.count(), 44);
        assert!(AuraBatch::new("aura_gold", true).unwrap().count() <= 44);
        assert!(AuraBatch::new("aura_frost", false).unwrap().count() <= 48);
        assert!(AuraBatch::new("aura_nope", true).is_some()); // aura_* personalizada
        assert!(AuraBatch::new("nope", true).is_none());
    }

    #[test]
    fn orbits_use_radius_and_flicker_only_needs_time() {
        let gold = AuraBatch::new("aura_gold", true).unwrap();
        assert_eq!(gold.style.orbit, AuraOrbit::Circular);
        let p0 = gold.points(0.0);
        let p1 = gold.points(1.3);
        assert_eq!(p0.len(), gold.count());
        assert_eq!(p1.len(), gold.count());
        assert_ne!(p0, p1);
        // Orbita circular: radio XY ~ radius*radius_mul, con vaiven solo en Y.
        for (p, inst) in p0.iter().zip(gold.instances()) {
            let r = (p.position[0] * p.position[0] + p.position[2] * p.position[2]).sqrt();
            assert!((r - gold.style.radius * inst.radius).abs() < 1e-3);
            assert!(p.position[1].abs() <= gold.style.height * inst.height + 1e-4);
            assert!((0.3..=1.0).contains(&p.alpha));
        }
        // Velocidad: dos evaluaciones en el mismo time son identicas (sin estado oculto).
        assert_eq!(gold.points(2.5), gold.points(2.5));
        // Orbita esferica: altura real (no plana) y puntos fuera del plano y=0.
        let frost = AuraBatch::new("aura_frost", true).unwrap();
        let sphere = frost.points(0.7);
        assert!(sphere.iter().any(|p| p.position[1] > 1.0));
        assert!(sphere.iter().any(|p| p.position[1] < -1.0));
        // El parpadeo cambia la opacidad con el tiempo.
        let a = frost.points(0.0).iter().map(|p| p.alpha).collect::<Vec<_>>();
        let b = frost.points(0.35).iter().map(|p| p.alpha).collect::<Vec<_>>();
        assert_ne!(a, b);
        assert!(AURA_WGSL.contains("aura.time") && AURA_WGSL.contains("@vertex"));
    }
}
