/* Tourner les pages d'un mouvement de tête (caméra frontale).
   Pencher la tête vers l'épaule droite = page suivante, vers la gauche = page précédente.
   Détection de visage MediaPipe (BlazeFace, Apache-2.0), entièrement sur l'appareil :
   aucune image n'est enregistrée ni envoyée. */
'use strict';

window.tete = (() => {
  const SEUILS = { fort: 9, moyen: 14, faible: 20 };   // inclinaison en degrés
  const MAINTIEN = 220;     // ms de tête penchée avant de tourner
  const INTERVALLE = 90;    // ms entre deux analyses (~11 images/s)

  let detecteur = null, chargement = null;
  let flux = null, capture = null, video = null, minuterie = null;
  let actif = false, cb = null, options = {};
  // état du geste
  let base = null, arme = true, depuis = 0, sens = 0, calme = 0, vuA = 0;

  function charger() {
    if (detecteur) return Promise.resolve(detecteur);
    if (!chargement) {
      chargement = import('./mediapipe/vision_bundle.mjs').then(mp => mp.FaceDetector.createFromOptions({
        wasmLoaderPath: '/app/mediapipe/vision_wasm_internal.js',
        wasmBinaryPath: '/app/mediapipe/vision_wasm_internal.wasm'
      }, {
        baseOptions: { modelAssetPath: '/app/mediapipe/blaze_face_short_range.tflite', delegate: 'CPU' },
        runningMode: 'VIDEO',
        minDetectionConfidence: 0.5
      })).then(d => (detecteur = d)).catch(e => { chargement = null; throw e; });
    }
    return chargement;
  }

  /** Inclinaison de la tête (degrés) à partir des deux yeux ; positif = penchée vers l'épaule droite. */
  function inclinaison(det) {
    const k = det.keypoints;
    if (!k || k.length < 2) return null;
    // BlazeFace : 0 = œil droit de la personne, 1 = œil gauche (image non inversée)
    const a = Math.atan2(k[1].y - k[0].y, k[1].x - k[0].x) * 180 / Math.PI;
    return -a;
  }

  function analyser(t, angle) {
    if (angle === null) { depuis = 0; return; }
    if (base === null) base = angle;
    const d = angle - base;
    const seuil = SEUILS[options.sensibilite] || SEUILS.moyen;
    if (Math.abs(d) < seuil * 0.5) {
      // tête droite : on suit lentement la position naturelle, et on réarme
      base += (angle - base) * 0.08;
      if (!arme) { if (!calme) calme = t; if (t - calme > 120) { arme = true; calme = 0; } }
      depuis = 0;
      return;
    }
    calme = 0;
    if (!arme) return;
    const s = d > 0 ? 1 : -1;
    if (Math.abs(d) >= seuil) {
      if (!depuis || s !== sens) { depuis = t; sens = s; }
      else if (t - depuis >= MAINTIEN) {
        arme = false; depuis = 0;
        if (cb) cb(options.inverser ? -s : s);
      }
    } else depuis = 0;
  }

  async function image() {
    if (capture) {
      try { return await capture.grabFrame(); } catch (e) { /* repli sur la vidéo */ }
    }
    return video && video.readyState >= 2 ? video : null;
  }

  async function boucle() {
    if (!actif) return;
    const debut = performance.now();
    try {
      const img = await image();
      if (img && actif && detecteur) {
        const r = detecteur.detectForVideo(img, debut);
        if (img.close) img.close();
        const dets = (r && r.detections) || [];
        // le visage le plus grand : celui du lecteur
        let m = null;
        for (const d of dets) if (!m || d.boundingBox.width > m.boundingBox.width) m = d;
        const angle = m ? inclinaison(m) : null;
        if (m) vuA = debut;
        if (options.surEtat) options.surEtat({ vu: !!m, angle: angle === null || base === null ? null : angle - base });
        analyser(debut, angle);
      }
    } catch (e) { /* image ratée : on continue */ }
    if (actif) minuterie = setTimeout(boucle, Math.max(10, INTERVALLE - (performance.now() - debut)));
  }

  async function demarrer(rappel, opts) {
    cb = rappel; options = opts || {};
    if (actif) return;
    actif = true;
    base = null; arme = true; depuis = 0; calme = 0;
    try {
      await charger();
      if (!actif) return;
      const f = await navigator.mediaDevices.getUserMedia({
        video: { facingMode: 'user', width: { ideal: 320 }, height: { ideal: 240 }, frameRate: { ideal: 15, max: 15 } },
        audio: false
      });
      if (!actif) { f.getTracks().forEach(t => t.stop()); return; }
      flux = f;
      const piste = f.getVideoTracks()[0];
      if (window.ImageCapture) capture = new ImageCapture(piste);
      video = document.createElement('video');
      video.muted = true; video.playsInline = true; video.srcObject = f;
      video.play().catch(() => { /* ImageCapture suffit */ });
      boucle();
    } catch (e) {
      arreter();
      throw e;
    }
  }

  function arreter() {
    actif = false;
    clearTimeout(minuterie);
    if (flux) flux.getTracks().forEach(t => t.stop());
    if (video) { video.pause(); video.srcObject = null; }
    flux = capture = video = null;
  }

  return {
    demarrer, arreter, charger,
    actif: () => actif,
    vuRecemment: () => performance.now() - vuA < 1500,
    _analyser: analyser, _inclinaison: inclinaison, _options: o => { options = o; }
  };
})();
