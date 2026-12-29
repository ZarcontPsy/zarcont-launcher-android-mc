<p align="center">
  <img src="docs/media/zarcont/banner.webp" alt="Zarcont Launcher: Minecraft: Java Edition en tu Android, con un motor nativo escrito en Rust" width="100%">
</p>

<p align="center">
  <img src="https://img.shields.io/badge/versi%C3%B3n-0.4.9.13-8B78FF" alt="Versión 0.4.9.13">
  <img src="https://img.shields.io/badge/Minecraft%20Java-26.4.1-F0795A" alt="Minecraft Java 26.4.1">
  <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84" alt="Android 8.0 o superior">
  <img src="https://img.shields.io/badge/estado-experimental-F2C46B" alt="Estado: experimental">
  <a href="LICENSE"><img src="https://img.shields.io/badge/licencia-LGPL--3.0-4C8DFF" alt="Licencia LGPL 3.0"></a>
</p>

<p align="center">
  <a href="#qué-incluye"><b>Qué incluye</b></a> ·
  <a href="#requisitos"><b>Requisitos</b></a> ·
  <a href="#compilar"><b>Compilar</b></a> ·
  <a href="#preguntas-frecuentes"><b>Preguntas</b></a> ·
  <a href="APOYAR.md"><b>💜 Apoyar el proyecto</b></a>
</p>

# Zarcont Launcher para Android

**Minecraft: Java Edition 26.4.1 reescrito en Rust, como app nativa de Android.** Juegas con tu propia cuenta y tu propia copia del juego. Zarcont es gratis, de código abierto y no oficial.

> [!IMPORTANT]
> Necesitas una cuenta de Microsoft que tenga **Minecraft: Java Edition**. El launcher lo comprueba antes de descargar los archivos del juego y antes de jugar.

<table>
  <tr>
    <td width="50%"><img src="docs/media/readme/survival.webp" alt="Aldea en modo supervivencia"></td>
    <td width="50%"><img src="docs/media/readme/multiplayer.webp" alt="Dos jugadores en la misma aldea"></td>
  </tr>
  <tr>
    <td width="50%"><img src="docs/media/readme/sunset.webp" alt="Atardecer sobre un bosque de cerezos"></td>
    <td width="50%"><img src="docs/media/readme/nether.webp" alt="Bosque carmesí del Nether"></td>
  </tr>
</table>

<p align="center"><sub>Capturas del motor Horizon, en el que se basa Zarcont.</sub></p>

## Qué incluye

| | |
|---|---|
| ⚡ **Rendimiento** | Perfiles Auto, Low-end, Balanced y Quality según la RAM, resolución dinámica y control de FPS por temperatura. |
| 👥 **Amigos** | Partidas por la misma Wi-Fi o por Tailscale con códigos de invitación cifrados, sin abrir puertos del router. |
| 🎨 **Skins y cosméticos** | Editor de skins por piezas, armario por capas, cosméticos 3D y auras. |
| 📦 **Contenido** | Mods de Horizon, y resource packs y shaders de Modrinth, con actualización automática. |
| 🎮 **Controles** | Táctiles con distribución editable, teclado, ratón y mando. |
| 🔐 **Tu cuenta** | Inicias sesión con un código en la página de Microsoft: la app nunca ve tu contraseña. La sesión se guarda en los archivos privados de la app y se renueva sola. |

## Requisitos

- Android 8.0 o superior en un dispositivo **arm64-v8a**.
- GPU con **Vulkan**. OpenGL ES sirve de reserva, pero falla en algunas GPU Adreno.
- 4 GB de RAM o más, recomendados.
- Una cuenta con **Minecraft: Java Edition** e internet para la primera descarga.

## Compilar

Este repositorio publica **solo el código fuente**. Necesitas Rust, `cargo-ndk`, el SDK de Android y el NDK r27.

1. Prepara el entorno con la guía [`ANDROID.md`](ANDROID.md).
2. Lee [`BUILD-NOTES.md`](packaging/android/BUILD-NOTES.md): el juego necesita una biblioteca estándar de Rust modificada, y ese parche no está en el repositorio.
3. Genera los datos derivados de tu copia del juego con `packaging/android/make_derived_pack.sh`. No los publicamos porque proceden del juego de Mojang.
4. Crea el APK:

```sh
./packaging/android/build_apk.sh
```

> [!WARNING]
> Haz una copia de tus mundos antes de cambiar a un APK firmado con otra clave: Android obliga a desinstalar el anterior.

> [!NOTE]
> Si publicas tu propia edición, registra tu app en Microsoft y cambia `CLIENT_ID` en [`Msa.java`](packaging/android/java/dev/horizonlab/horizon/Msa.java). No uses el identificador de Zarcont.

## Preguntas frecuentes

**¿Ya se puede iniciar sesión?** Todavía no: el inicio de sesión de Zarcont está pendiente de la aprobación de Mojang.

**¿Puedo jugar sin comprar Minecraft?** No. Hace falta una cuenta que tenga Minecraft: Java Edition.

**¿Puedo jugar sin internet?** Sí, mientras la sesión siga vigente. Cuando caduca, hace falta conexión para renovarla.

**¿Incluye archivos de Minecraft?** No. El launcher los descarga desde los servidores de Mojang después de comprobar tu cuenta.

**¿Es estable?** Todavía es experimental y esta edición no se ha probado en un dispositivo físico. Guarda copias de tus mundos.

**¿Donar da ventajas?** No. Todo el contenido es igual para todos.

## 💜 Apoyar el proyecto

Zarcont se hace en tiempo libre. Tu apoyo ayuda a seguir con las mejoras, los cosméticos y assets propios, y las pruebas en más dispositivos. También ayudas si reportas errores, traduces o compartes el proyecto.

**[Ver cómo apoyar →](APOYAR.md)**

<details>
<summary><b>Notas técnicas: nombres que se conservan de Horizon</b></summary>

<br>

- **ID de la app y proveedores:** `dev.horizonlab.horizon`. Cambiarlo rompería las actualizaciones y las rutas de datos existentes.
- **Archivos, carpetas y variables:** `horizon-*`, `Horizon/` y `HORIZON_*`.
- **Servicios:** el registro firmado de Horizon, Modrinth, MineSkin y Mojang.
- **Avisos legales:** `LICENSE`, `LICENSES/`, `THIRD_PARTY_NOTICES.md` y las licencias OFL de las fuentes.

</details>

## Créditos y licencia

- **[Horizon](https://github.com/horizon-rust/horizon)**: el juego y el motor originales ([README original](README.upstream.md)).
- **[Rayan-XOO](https://github.com/Rayan-XOO/horizon)**: el port original a Android ([README original](README.rayan.md)).
- **Zarcont**: esta edición, una modificación no oficial.

Licencia [LGPL-3.0 o posterior](LICENSE). Los componentes de terceros conservan las suyas: [avisos](THIRD_PARTY_NOTICES.md).

---

<p align="center"><sub>
NO ES UN PRODUCTO OFICIAL DE MINECRAFT. NO ESTÁ APROBADO POR MOJANG O MICROSOFT NI ASOCIADO CON ELLOS.<br>
Minecraft es una marca de Mojang Synergies AB.
</sub></p>
