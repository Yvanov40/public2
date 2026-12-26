package fr.minilauncher;

import java.util.Arrays;
import java.util.PriorityQueue;

/**
 * Profondeur estimée d'une photo, sans réseau ni modèle : ce qui se détache des bords de l'image,
 * ce qui est net et ce qui est en bas est proche ; le reste est loin. Java pur (testable hors
 * Android).
 */
final class DepthMap {

    private DepthMap() {
    }

    /** px : image réduite w×h (0xRRGGBB). Renvoie la profondeur par pixel : 0 loin, 1 proche. */
    static float[] compute(int[] px, int w, int h) {
        int n = w * h;
        float[][] c = new float[3][n]; // clarté, et deux axes de couleur
        for (int i = 0; i < n; i++) {
            float r = (px[i] >> 16 & 255) / 255f, g = (px[i] >> 8 & 255) / 255f, b = (px[i] & 255) / 255f;
            c[0][i] = 0.3f * r + 0.59f * g + 0.11f * b;
            c[1][i] = (r - g) * 0.8f;
            c[2][i] = (0.5f * (r + g) - b) * 0.8f;
        }
        float[][] s = new float[3][];
        for (int k = 0; k < 3; k++) s[k] = blur(c[k], w, h, 1);

        // Détachement : distance de couleur cumulée depuis les bords (haut, gauche, droite). Un
        // sujet qui touche le bas de l'image reste un sujet.
        float[] far = new float[n];
        Arrays.fill(far, Float.MAX_VALUE);
        PriorityQueue<float[]> q = new PriorityQueue<>((a, b) -> Float.compare(a[0], b[0]));
        for (int y = 0; y < h * 0.75f; y++) {
            seed(q, far, y * w);
            seed(q, far, y * w + w - 1);
        }
        for (int x = 0; x < w; x++) seed(q, far, x);
        int[] dx = {1, -1, 0, 0}, dy = {0, 0, 1, -1};
        while (!q.isEmpty()) {
            float[] e = q.poll();
            int i = (int) e[1];
            if (e[0] > far[i]) continue;
            int x = i % w, y = i / w;
            for (int k = 0; k < 4; k++) {
                int nx = x + dx[k], ny = y + dy[k];
                if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue;
                int j = ny * w + nx;
                float d = 0;
                for (int m = 0; m < 3; m++) d += (s[m][i] - s[m][j]) * (s[m][i] - s[m][j]);
                float nd = e[0] + Math.max(0f, (float) Math.sqrt(d) - 0.025f) + 0.0008f;
                if (nd < far[j]) {
                    far[j] = nd;
                    q.add(new float[]{nd, j});
                }
            }
        }
        normalize(far);
        // Un sujet bouge d'un bloc : au-delà d'un seuil, tout est au même plan.
        for (int i = 0; i < n; i++) {
            float k = Math.min(1f, far[i] / 0.38f);
            far[i] = k * k * (3 - 2 * k);
        }
        far = blur(far, w, h, 1);

        // Netteté locale : le flou d'arrière-plan est loin.
        float[] sharp = new float[n];
        for (int i = 0; i < n; i++) sharp[i] = Math.abs(c[0][i] - s[0][i]);
        sharp = blur(blur(sharp, w, h, 4), w, h, 4);
        normalize(sharp);

        float[] d = new float[n];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                float low = y / (float) (h - 1);
                d[i] = 0.7f * far[i] + 0.08f * sharp[i] + 0.22f * low * low;
            }
        }
        // Lissage : la photo se courbe sans se déchirer.
        d = blur(blur(d, w, h, 3), w, h, 2);
        normalize(d);
        return d;
    }

    private static void seed(PriorityQueue<float[]> q, float[] far, int i) {
        if (far[i] == 0f) return;
        far[i] = 0f;
        q.add(new float[]{0f, i});
    }

    /** Étale entre 0 et 1, en ignorant les 3 % extrêmes. */
    private static void normalize(float[] v) {
        float[] o = v.clone();
        Arrays.sort(o);
        float lo = o[(int) (o.length * 0.03f)], hi = o[(int) (o.length * 0.97f)];
        for (int i = 0; i < v.length; i++) v[i] = Math.max(0f, Math.min(1f, (v[i] - lo) / Math.max(1e-4f, hi - lo)));
    }

    /** Flou carré de rayon r. */
    private static float[] blur(float[] v, int w, int h, int r) {
        float[] t = new float[v.length], o = new float[v.length];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            float a = 0;
            for (int k = -r; k <= r; k++) a += v[y * w + Math.max(0, Math.min(w - 1, x + k))];
            t[y * w + x] = a / (2 * r + 1);
        }
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            float a = 0;
            for (int k = -r; k <= r; k++) a += t[Math.max(0, Math.min(h - 1, y + k)) * w + x];
            o[y * w + x] = a / (2 * r + 1);
        }
        return o;
    }

    /** Valeur en un point (u, v entre 0 et 1), interpolée. */
    static float at(float[] d, int w, int h, float u, float v) {
        float x = Math.max(0, Math.min(1, u)) * (w - 1), y = Math.max(0, Math.min(1, v)) * (h - 1);
        int x0 = (int) x, y0 = (int) y, x1 = Math.min(w - 1, x0 + 1), y1 = Math.min(h - 1, y0 + 1);
        float fx = x - x0, fy = y - y0;
        return (d[y0 * w + x0] * (1 - fx) + d[y0 * w + x1] * fx) * (1 - fy)
                + (d[y1 * w + x0] * (1 - fx) + d[y1 * w + x1] * fx) * fy;
    }

    /** Plus grand décalage (px) avant que deux points voisins du maillage ne se croisent. */
    static float limit(float[] depth, int nx, int ny, float w, float h) {
        float gx = 1e-4f, gy = 1e-4f;
        for (int j = 0; j <= ny; j++) {
            for (int i = 0; i <= nx; i++) {
                int k = j * (nx + 1) + i;
                if (i < nx) gx = Math.max(gx, Math.abs(depth[k + 1] - depth[k]));
                if (j < ny) gy = Math.max(gy, Math.abs(depth[k + nx + 1] - depth[k]));
            }
        }
        return 0.7f / 1.8f * Math.min(w / nx / gx, h / ny / gy);
    }

    /**
     * Sommets du maillage (nx+1)×(ny+1) d'une photo W×H, vue sous l'inclinaison (tx, ty) de −1 à 1 :
     * le proche part à l'opposé du loin, de {@code amp} pixels au plus. {@code out} : x, y, x, y…
     */
    static void mesh(float[] depth, int nx, int ny, float w, float h, float tx, float ty, float amp, float[] out) {
        // Agrandie juste assez pour que les bords ne se découvrent jamais.
        float zx = 1f + 2.2f * amp / w, zy = 1f + 2.2f * amp / h;
        int k = 0;
        for (int j = 0; j <= ny; j++) {
            for (int i = 0; i <= nx; i++) {
                float d = (depth[j * (nx + 1) + i] - 0.45f) * 1.8f; // −0,8 loin … +1 proche
                out[k++] = w / 2 + (w * i / nx - w / 2) * zx - tx * amp * d;
                out[k++] = h / 2 + (h * j / ny - h / 2) * zy + ty * amp * d;
            }
        }
    }
}
