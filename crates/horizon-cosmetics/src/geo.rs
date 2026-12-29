//! Fase 2 (parser): Bedrock / Blockbench `.geo.json` ligero -> `Part` + malla estatica.
//!
//! Soporta `minecraft:geometry` como objeto o lista, `description.texture_width/height`,
//! huesos con `name`, `parent`, `pivot`, `rotation` (grados) y cubos con `origin`, `size`,
//! `pivot`, `rotation`, `inflate`, `mirror` y `uv` en las dos formas de Blockbench:
//! caja `[u, v]` (desplegado de Minecraft) o por cara `{north|south|east|west|up|down:`
//! `{uv, uv_size}}`. Las coordenadas quedan en pixeles de modelo (1/16 bloque, y hacia abajo)
//! en el espacio del hueso al que se ancla el cosmetico.
//!
//! Cada cubo se hornea a quads dentro del `Part` de su hueso: el hueso conserva su `pivot`
//! local y su `rotation` como `pose`, de modo que las animaciones (aleteo, balanceo) giran
//! alrededor del pivote correcto. `StaticMesh` aplana todo el arbol en un unico buffer de
//! vertices + indices para subirlo una vez a la GPU.

use std::collections::HashMap;

use glam::{EulerRot, Mat4, Quat, Vec3};
use serde::Deserialize;

use crate::item::cube_faces;
use crate::{Face, Part, Pose};

#[derive(Clone, Debug)]
pub struct GeoModel {
    pub identifier: String,
    pub texture_width: u32,
    pub texture_height: u32,
    /// Raiz "cosmetic" (pose identidad) con un hijo por hueso raiz.
    pub root: Part,
}

impl GeoModel {
    pub fn face_count(&self) -> usize {
        fn count(p: &Part) -> usize {
            p.faces.len() + p.children.iter().map(count).sum::<usize>()
        }
        count(&self.root)
    }

    /// Malla estatica unica (reposo) para un VertexBuffer + IndexBuffer por cosmetico.
    pub fn static_mesh(&self) -> StaticMesh {
        StaticMesh::from_parts(&self.root)
    }
}

/// Vertice de la malla estatica: posicion en pixeles de modelo, normal y UV normalizado.
#[repr(C)]
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct MeshVertex {
    pub position: [f32; 3],
    pub normal: [f32; 3],
    pub uv: [f32; 2],
}

/// Un unico VertexBuffer + IndexBuffer estatico (triangulos) por cosmetico.
#[derive(Clone, Debug, PartialEq, Default)]
pub struct StaticMesh {
    pub vertices: Vec<MeshVertex>,
    pub indices: Vec<u32>,
}

impl StaticMesh {
    /// Hornea el arbol de `Part` en reposo (pose de cada parte aplicada).
    pub fn from_parts(root: &Part) -> Self {
        let mut mesh = StaticMesh::default();
        fn walk(part: &Part, parent: Mat4, mesh: &mut StaticMesh) {
            let m = parent * crate::pose_matrix(part.pose);
            let normal_m = glam::Mat3::from_mat4(m);
            for face in &part.faces {
                let base = mesh.vertices.len() as u32;
                let n = (normal_m * Vec3::from_array(face.normal)).normalize_or_zero().to_array();
                for v in face.vertices {
                    // pose_matrix traslada en bloques (1/16): los vertices van en pixeles de modelo.
                    let p = m.transform_point3(Vec3::new(v[0] / 16.0, v[1] / 16.0, v[2] / 16.0)) * 16.0;
                    mesh.vertices.push(MeshVertex {
                        position: p.to_array(),
                        normal: n,
                        uv: [v[3], v[4]],
                    });
                }
                mesh.indices.extend_from_slice(&[base, base + 1, base + 2, base, base + 2, base + 3]);
            }
            for child in &part.children {
                walk(child, m, mesh);
            }
        }
        walk(root, Mat4::IDENTITY, &mut mesh);
        mesh
    }

    pub fn triangle_count(&self) -> usize {
        self.indices.len() / 3
    }

    /// Caja envolvente (min, max) en pixeles de modelo.
    pub fn bounds(&self) -> Option<([f32; 3], [f32; 3])> {
        let mut lo = [f32::INFINITY; 3];
        let mut hi = [f32::NEG_INFINITY; 3];
        for v in &self.vertices {
            for k in 0..3 {
                lo[k] = lo[k].min(v.position[k]);
                hi[k] = hi[k].max(v.position[k]);
            }
        }
        self.vertices.first().map(|_| (lo, hi))
    }
}

#[derive(Deserialize)]
struct RawFile {
    #[serde(rename = "minecraft:geometry")]
    geometry: GeometryList,
}

#[derive(Deserialize)]
#[serde(untagged)]
enum GeometryList {
    Many(Vec<RawGeometry>),
    One(RawGeometry),
}

#[derive(Deserialize)]
struct RawGeometry {
    #[serde(default)]
    description: RawDescription,
    #[serde(default)]
    bones: Vec<RawBone>,
}

#[derive(Deserialize)]
struct RawDescription {
    #[serde(default)]
    identifier: String,
    #[serde(default = "default_tex")]
    texture_width: u32,
    #[serde(default = "default_tex")]
    texture_height: u32,
}

impl Default for RawDescription {
    fn default() -> Self {
        Self {
            identifier: String::new(),
            texture_width: 64,
            texture_height: 64,
        }
    }
}

fn default_tex() -> u32 {
    64
}

#[derive(Deserialize)]
struct RawBone {
    name: String,
    #[serde(default)]
    parent: Option<String>,
    #[serde(default)]
    pivot: [f32; 3],
    #[serde(default)]
    rotation: [f32; 3],
    #[serde(default)]
    cubes: Vec<RawCube>,
}

#[derive(Deserialize)]
struct RawCube {
    #[serde(default)]
    origin: [f32; 3],
    size: [f32; 3],
    #[serde(default)]
    pivot: [f32; 3],
    #[serde(default)]
    rotation: [f32; 3],
    #[serde(default)]
    inflate: f32,
    #[serde(default)]
    mirror: bool,
    uv: RawUv,
}

#[derive(Deserialize)]
#[serde(untagged)]
enum RawUv {
    Box([f32; 2]),
    Faces(HashMap<String, FaceUv>),
}

#[derive(Deserialize)]
#[serde(untagged)]
enum FaceUv {
    Full {
        uv: [f32; 2],
        #[serde(default)]
        uv_size: Option<[f32; 2]>,
    },
    Simple([f32; 2]),
}

fn finite3(v: [f32; 3], what: &str) -> Result<[f32; 3], String> {
    if v.iter().all(|x| x.is_finite()) {
        Ok(v)
    } else {
        Err(format!("{what}: coordenada no finita"))
    }
}

fn euler_deg(rotation: [f32; 3]) -> Quat {
    Quat::from_euler(
        EulerRot::ZYX,
        rotation[2].to_radians(),
        rotation[1].to_radians(),
        rotation[0].to_radians(),
    )
}

fn cube_matrix(cube: &RawCube) -> Mat4 {
    let rot = euler_deg(cube.rotation);
    let p = Vec3::from_array(cube.pivot);
    Mat4::from_translation(p) * Mat4::from_quat(rot) * Mat4::from_translation(-p)
}

/// Parsea un `.geo.json`. Si trae varias geometrias usa la primera.
pub fn parse_geo(bytes: &[u8]) -> Result<GeoModel, String> {
    let file: RawFile = serde_json::from_slice(bytes).map_err(|e| format!("geo.json: {e}"))?;
    let raw = match file.geometry {
        GeometryList::Many(mut list) => {
            if list.is_empty() {
                return Err("geo.json: minecraft:geometry vacio".into());
            }
            list.remove(0)
        }
        GeometryList::One(g) => g,
    };
    build_geo(raw)
}

fn build_geo(raw: RawGeometry) -> Result<GeoModel, String> {
    let tw = raw.description.texture_width.max(1) as f32;
    let th = raw.description.texture_height.max(1) as f32;
    if raw.bones.is_empty() {
        return Err("geo.json: sin huesos".into());
    }
    // Indice por nombre y validacion de padres.
    let mut index: HashMap<String, usize> = HashMap::new();
    for (i, b) in raw.bones.iter().enumerate() {
        if b.name.is_empty() || index.insert(b.name.clone(), i).is_some() {
            return Err(format!("geo.json: hueso vacio o repetido: {:?}", b.name));
        }
    }
    let mut children: Vec<Vec<usize>> = vec![Vec::new(); raw.bones.len()];
    let mut roots = Vec::new();
    for (i, b) in raw.bones.iter().enumerate() {
        match &b.parent {
            Some(parent) if !parent.is_empty() => {
                let pi = *index
                    .get(parent)
                    .ok_or_else(|| format!("geo.json: padre desconocido {parent:?} en {:?}", b.name))?;
                if pi == i {
                    return Err(format!("geo.json: hueso {} es su propio padre", b.name));
                }
                children[pi].push(i);
            }
            _ => roots.push(i),
        }
    }
    // Deteccion de ciclos (DFS con marca).
    fn has_cycle(i: usize, children: &[Vec<usize>], state: &mut [u8]) -> bool {
        match state[i] {
            1 => return true,
            2 => return false,
            _ => state[i] = 1,
        }
        for &c in &children[i] {
            if has_cycle(c, children, state) {
                return true;
            }
        }
        state[i] = 2;
        false
    }
    let mut state = vec![0u8; raw.bones.len()];
    for i in 0..raw.bones.len() {
        if has_cycle(i, &children, &mut state) {
            return Err("geo.json: jerarquia de huesos ciclica".into());
        }
    }
    // Construir primero cada hueso sin hijos y luego ensamblar el arbol.
    let built: Vec<Part> = raw
        .bones
        .iter()
        .map(|b| build_bone(b, &raw.bones, tw, th))
        .collect::<Result<_, _>>()?;
    fn assemble(idx: usize, children: &[Vec<usize>], built: &[Part]) -> Part {
        let mut part = built[idx].clone();
        part.children = children[idx].iter().map(|&c| assemble(c, children, built)).collect();
        part
    }
    let root_children = roots.iter().map(|&r| assemble(r, &children, &built)).collect();
    let _ = &built;
    let root = Part {
        name: "cosmetic".into(),
        pose: [0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0],
        faces: Vec::new(),
        children: root_children,
    };
    Ok(GeoModel {
        identifier: raw.description.identifier,
        texture_width: raw.description.texture_width.max(1),
        texture_height: raw.description.texture_height.max(1),
        root,
    })
}

fn build_bone(bone: &RawBone, all: &[RawBone], tw: f32, th: f32) -> Result<Part, String> {
    let pivot = finite3(bone.pivot, "pivot de hueso")?;
    let rotation = finite3(bone.rotation, "rotation de hueso")?;
    let parent_pivot = bone
        .parent
        .as_deref()
        .and_then(|p| all.iter().find(|b| b.name == p))
        .map(|b| b.pivot)
        .unwrap_or([0.0; 3]);
    // El pivot local es la diferencia con el padre: pose_matrix traslada y rota alrededor del pivote.
    let local = [pivot[0] - parent_pivot[0], pivot[1] - parent_pivot[1], pivot[2] - parent_pivot[2]];
    let mut faces = Vec::new();
    for cube in &bone.cubes {
        let origin = finite3(cube.origin, "origin")?;
        let size = finite3(cube.size, "size")?;
        if size.iter().any(|s| *s < 0.0) || !cube.inflate.is_finite() {
            return Err(format!("geo.json: cubo invalido en hueso {:?}", bone.name));
        }
        let rot = euler_deg(finite3(cube.rotation, "rotation de cubo")?);
        let matrix = cube_matrix(cube);
        let normal_m = glam::Mat3::from_quat(rot);
        let mut raw_faces = match &cube.uv {
            RawUv::Box(uv) => cube_faces(origin, size, *uv, cube.inflate, cube.mirror, [tw, th]),
            RawUv::Faces(map) => per_face_uv(origin, size, cube.inflate, cube.mirror, map, [tw, th])?,
        };
        for face in &mut raw_faces {
            for v in &mut face.vertices {
                let p = matrix.transform_point3(Vec3::new(v[0], v[1], v[2]));
                v[0] = p.x - pivot[0];
                v[1] = p.y - pivot[1];
                v[2] = p.z - pivot[2];
            }
            let n = normal_m * Vec3::from_array(face.normal);
            face.normal = n.normalize_or_zero().to_array();
        }
        faces.extend(raw_faces);
    }
    let pose: Pose = [
        local[0],
        local[1],
        local[2],
        rotation[0].to_radians(),
        rotation[1].to_radians(),
        rotation[2].to_radians(),
        1.0,
        1.0,
        1.0,
    ];
    Ok(Part {
        name: bone.name.clone(),
        pose,
        faces,
        children: Vec::new(),
    })
}

/// UV por cara: genera los mismos 6 quads que el desplegado de caja pero con el rectangulo de
/// cada cara (`north/south/east/west/up/down`), en el orden de caras de Minecraft.
fn per_face_uv(
    origin: [f32; 3],
    size: [f32; 3],
    inflate: f32,
    mirror: bool,
    map: &HashMap<String, FaceUv>,
    [tw, th]: [f32; 2],
) -> Result<Vec<Face>, String> {
    // Reutiliza cube_faces para las posiciones/normales exactas de las 6 caras; sustituye UVs.
    let base = cube_faces(origin, size, [0.0, 0.0], inflate, mirror, [tw, th]);
    let [w, h, d] = size;
    let keys = ["down", "up", "west", "north", "east", "south"];
    let default_dims = [[w, d], [w, d], [d, h], [w, h], [d, h], [w, h]];
    let mut out = Vec::with_capacity(6);
    for (i, mut face) in base.into_iter().enumerate() {
        let key = keys[i];
        // Blockbench usa "east"/"west"/"north"/"south"/"up"/"down"; algunos exportes usan +x/-x...
        let alias = match key {
            "down" => ["down", "-y"].as_slice(),
            "up" => ["up", "+y"].as_slice(),
            "west" => ["west", "-x"].as_slice(),
            "east" => ["east", "+x"].as_slice(),
            "north" => ["north", "-z"].as_slice(),
            _ => ["south", "+z"].as_slice(),
        };
        let Some(entry) = alias.iter().find_map(|k| map.get(*k)) else {
            // Sin rectangulo para esta cara: queda fuera de la textura con UV (0,0) repetido.
            for v in &mut face.vertices {
                v[3] = 0.0;
                v[4] = 0.0;
            }
            out.push(face);
            continue;
        };
        let (uv, uv_size) = match entry {
            FaceUv::Simple(uv) => (*uv, default_dims[i]),
            FaceUv::Full { uv, uv_size } => (*uv, uv_size.unwrap_or(default_dims[i])),
        };
        let (u0, v0, u1, v1) = (uv[0] / tw, uv[1] / th, (uv[0] + uv_size[0]) / tw, (uv[1] + uv_size[1]) / th);
        // Mismo remapeo de esquinas que box_faces: (u1,v0), (u0,v0), (u0,v1), (u1,v1).
        let remap = [[u1, v0], [u0, v0], [u0, v1], [u1, v1]];
        for (k, v) in face.vertices.iter_mut().enumerate() {
            v[3] = remap[k][0];
            v[4] = remap[k][1];
        }
        if mirror {
            // cube_faces ya invirtio el orden de vertices cuando mirror=true; no se toca.
        }
        out.push(face);
    }
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    const GEO: &str = r#"{
      "format_version": "1.12.0",
      "minecraft:geometry": [{
        "description": {"identifier": "geometry.test", "texture_width": 64, "texture_height": 64},
        "bones": [
          {"name": "body", "pivot": [0, 12, 0], "rotation": [0, 0, 0],
           "cubes": [{"origin": [-4, 0, -2], "size": [8, 12, 4], "pivot": [0, 0, 0], "rotation": [0, 0, 0], "uv": [0, 0]}]},
          {"name": "arm", "parent": "body", "pivot": [6, 12, 0], "rotation": [0, 0, -15],
           "cubes": [{"origin": [5, 0, -1.5], "size": [2, 10, 3], "pivot": [6, 12, 0], "rotation": [10, 0, 0],
                      "uv": {"north": {"uv": [0, 0], "uv_size": [2, 10]}, "south": [2, 0], "up": {"uv": [4, 0]}}}]}
        ]
      }]
    }"#;

    #[test]
    fn parses_bones_pivots_box_and_per_face_uv() {
        let geo = parse_geo(GEO.as_bytes()).unwrap();
        assert_eq!(geo.identifier, "geometry.test");
        assert_eq!(geo.root.name, "cosmetic");
        assert_eq!(geo.root.children.len(), 1);
        let body = &geo.root.children[0];
        assert_eq!(body.name, "body");
        assert_eq!(body.faces.len(), 6);
        // pivote local del cuerpo: [0,12,0] y del brazo respecto al cuerpo: [6,0,0]
        assert_eq!([body.pose[0], body.pose[1], body.pose[2]], [0.0, 12.0, 0.0]);
        let arm = &body.children[0];
        assert_eq!([arm.pose[0], arm.pose[1], arm.pose[2]], [6.0, 0.0, 0.0]);
        assert!((arm.pose[5] - (-15.0f32).to_radians()).abs() < 1e-5);
        assert_eq!(arm.faces.len(), 6);
        // Los UV salen del mapa por cara (0,0)-(2,10) / 64: hay coordenadas 0, 10/64 y 2/64.
        let uvs: Vec<f32> = arm.faces.iter().flat_map(|f| f.vertices.iter().flat_map(|v| [v[3], v[4]])).collect();
        assert!(uvs.iter().any(|&u| (u - 0.0).abs() < 1e-5));
        assert!(uvs.iter().any(|&u| (u - 2.0 / 64.0).abs() < 1e-5));
        assert!(uvs.iter().any(|&v| (v - 10.0 / 64.0).abs() < 1e-5));
        let mesh = geo.static_mesh();
        assert_eq!(mesh.vertices.len(), 12 * 4);
        assert_eq!(mesh.indices.len(), 12 * 6);
        assert_eq!(mesh.triangle_count(), 12 * 2);
        let (lo, hi) = mesh.bounds().unwrap();
        assert!(lo.iter().all(|v| v.is_finite()) && hi.iter().all(|v| v.is_finite()));
        // La malla tiene la posicion del brazo girada por la rotacion del hueso (-15 grados en Z).
        assert!(mesh.vertices.iter().any(|v| v.position[0] > 5.0));
    }

    #[test]
    fn rejects_missing_parent_and_cycle() {
        let bad = r#"{"minecraft:geometry":{"bones":[{"name":"a","parent":"nope"}]}}"#;
        assert!(parse_geo(bad.as_bytes()).unwrap_err().contains("padre desconocido"));
        let bad2 = r#"{"minecraft:geometry":{"bones":[{"name":"a","cubes":[]},{"name":"b","parent":"a"}]}}"#;
        assert!(parse_geo(bad2.as_bytes()).is_ok());
    }
}
