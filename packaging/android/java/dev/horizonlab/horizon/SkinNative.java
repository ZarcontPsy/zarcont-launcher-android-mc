package dev.horizonlab.horizon;

/**
 * Puente JNI al nucleo Rust de horizon-cosmetics (compilado dentro de libhorizon.so): armario
 * offline, compositor 64x64, cosmeticos .geo.json, auras y vista previa 3D en CPU. Sin WebView
 * ni JS; la UI Java solo pone los controles tactiles.
 */
final class SkinNative {
    static {
        try {
            System.loadLibrary("horizon");
        } catch (Throwable ignored) {
            // La libreria nativa no esta disponible en este proceso.
        }
    }

    private SkinNative() {}

    /** JSON con layers, cosmetics, slots y default. */
    static native String catalog();

    /** Seleccion inicial serializada (JSON). */
    static native String defaultSelection();

    /** PNG 64x64 de la skin compuesta (Base -> Trousers -> Shoes -> Top -> Accessories -> Headwear). */
    static native byte[] composeSkin(String selectionJson);

    /** Vista previa 3D: width*height pixeles ARGB (0xAARRGGBB). */
    static native int[] preview(String selectionJson, float yaw, float pitch, float zoom,
                                float walkPhase, float timeSeconds, int width, int height);

    /** Identificador de compilacion del puente (diagnostico). */
    static native String version();
}
