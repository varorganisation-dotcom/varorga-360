/*
 * Effets animés posés sur les vidéos VarOrga 360 (paillettes, cœurs, smileys…).
 * Même calcul que Particles.kt dans l'appli : chaque particule est une fonction du temps,
 * sans état, dans un repère 1080 x 1920.
 */
(function () {
  "use strict";
  const OR = ["#FFD86B", "#F5C542", "#FFF1B8", "#E8B13A"];
  const ARGENT = ["#FFFFFF", "#E6EEF5", "#C9D6E2", "#F4F8FB"];
  const MULTI = ["#F2D43A", "#8CCB3E", "#2C9C9E", "#2E7BBF", "#E94F64", "#F08A24", "#B45CD6"];
  const ROSE = ["#E94F64", "#FF7A90", "#FF4D6D", "#FFB3C1", "#D7263D"];

  // id, nom, mouvement, forme, nombre, taille, couleurs ou emojis, vitesse (cycles par seconde)
  const EFFETS = [
    { id: "aucun", nom: "Aucun" },
    { id: "paillettes_or", nom: "Paillettes or", mvt: "scintille", forme: "eclat", n: 70, taille: 26, couleurs: OR, v: 0.5 },
    { id: "paillettes_argent", nom: "Paillettes argent", mvt: "scintille", forme: "eclat", n: 70, taille: 26, couleurs: ARGENT, v: 0.5 },
    { id: "pluie_or", nom: "Pluie d'or", mvt: "tombe", forme: "confetti", n: 70, taille: 22, couleurs: OR, v: 0.22 },
    { id: "confettis", nom: "Confettis", mvt: "tombe", forme: "confetti", n: 65, taille: 26, couleurs: MULTI, v: 0.2 },
    { id: "coeurs", nom: "Cœurs", mvt: "monte", forme: "coeur", n: 26, taille: 60, couleurs: ROSE, v: 0.16 },
    { id: "smileys", nom: "Smileys", mvt: "monte", forme: "emoji", n: 18, taille: 80, emojis: ["😀", "😍", "🥳", "😂", "😎", "🤩", "😘"], v: 0.14 },
    { id: "etoiles", nom: "Étoiles", mvt: "scintille", forme: "etoile", n: 34, taille: 46, couleurs: OR.concat(["#FFFFFF"]), v: 0.4 },
    { id: "neige", nom: "Neige", mvt: "tombe", forme: "flocon", n: 90, taille: 18, couleurs: ["#FFFFFF"], v: 0.09 },
    { id: "bulles", nom: "Bulles", mvt: "monte", forme: "bulle", n: 24, taille: 70, couleurs: ["#FFFFFF"], v: 0.12 },
    { id: "petales", nom: "Pétales de rose", mvt: "tombe", forme: "petale", n: 34, taille: 40, couleurs: ROSE, v: 0.13 },
    { id: "ballons", nom: "Ballons", mvt: "monte", forme: "emoji", n: 12, taille: 110, emojis: ["🎈"], v: 0.11 },
    { id: "musique", nom: "Notes de musique", mvt: "monte", forme: "emoji", n: 16, taille: 76, emojis: ["🎵", "🎶"], v: 0.15 },
    { id: "noel", nom: "Noël", mvt: "tombe", forme: "emoji", n: 18, taille: 70, emojis: ["❄️", "⭐", "🎄", "🎁", "❄️"], v: 0.1 },
    { id: "feux", nom: "Feux d'artifice", mvt: "explose", forme: "eclat", n: 5, taille: 14, couleurs: MULTI.concat(OR), v: 0.45 },
    { id: "lumieres", nom: "Lumières de soirée", mvt: "flotte", forme: "bokeh", n: 18, taille: 150, couleurs: ["#F2D43A", "#2C9C9E", "#E94F64", "#8CCB3E", "#2E7BBF"], v: 0.05 },
  ];

  const W = 1080, H = 1920;
  const hasard = (i, k) => { const x = Math.sin(i * 127.1 + k * 311.7) * 43758.5453; return x - Math.floor(x); };
  const frac = (x) => x - Math.floor(x);

  function eclat(g, x, y, s, c, a) {
    g.globalAlpha = a; g.fillStyle = c;
    g.beginPath();
    g.moveTo(x, y - s); g.quadraticCurveTo(x, y, x + s, y); g.quadraticCurveTo(x, y, x, y + s);
    g.quadraticCurveTo(x, y, x - s, y); g.quadraticCurveTo(x, y, x, y - s); g.fill();
    g.globalAlpha = a * 0.35; g.beginPath(); g.arc(x, y, s * 0.45, 0, 6.2832); g.fill();
  }
  function etoile(g, x, y, s, c, a, rot) {
    g.globalAlpha = a; g.fillStyle = c; g.beginPath();
    for (let k = 0; k < 10; k++) {
      const r = k % 2 ? s * 0.45 : s, an = rot + k * Math.PI / 5 - Math.PI / 2;
      k ? g.lineTo(x + r * Math.cos(an), y + r * Math.sin(an)) : g.moveTo(x + r * Math.cos(an), y + r * Math.sin(an));
    }
    g.closePath(); g.fill();
  }
  function coeur(g, x, y, s, c, a, rot) {
    g.save(); g.translate(x, y); g.rotate(rot); g.globalAlpha = a; g.fillStyle = c;
    g.beginPath(); g.moveTo(0, s * 0.35);
    g.bezierCurveTo(-s * 0.9, -s * 0.25, -s * 0.45, -s * 0.95, 0, -s * 0.45);
    g.bezierCurveTo(s * 0.45, -s * 0.95, s * 0.9, -s * 0.25, 0, s * 0.35);
    g.fill(); g.restore();
  }

  /** Dessine l'effet au temps t (secondes) dans un contexte déjà mis à l'échelle 1080 x 1920. */
  function dessiner(g, id, t) {
    const e = EFFETS.find(x => x.id === id);
    if (!e || !e.mvt) return;
    g.save();
    for (let i = 0; i < e.n; i++) {
      const r = (k) => hasard(i + 1, k);
      const taille = e.taille * (0.6 + r(7) * 0.8);
      const couleur = e.couleurs ? e.couleurs[Math.floor(r(9) * e.couleurs.length)] : "#fff";
      let x = r(3) * W, y = r(4) * H, a = 1;
      const p = frac(t * e.v * (0.7 + r(1) * 0.6) + r(2));
      if (e.mvt === "tombe") { y = -80 + p * (H + 160); x += Math.sin(t * (0.6 + r(5)) + r(6) * 6.28) * 40; }
      if (e.mvt === "monte") { y = H + 100 - p * (H + 200); x += Math.sin(t * (0.8 + r(5)) + r(6) * 6.28) * 50; a = Math.min(1, p * 5, (1 - p) * 5); }
      if (e.mvt === "scintille") { y += p * 120; a = Math.pow(Math.sin(Math.PI * frac(t * (0.6 + r(5)) + r(6))), 2); }
      if (e.mvt === "flotte") { x += Math.sin(t * 0.3 + r(5) * 6.28) * 120; y += Math.cos(t * 0.25 + r(6) * 6.28) * 120; a = 0.18 + 0.12 * Math.sin(t + r(8) * 6.28); }
      const rot = t * (r(8) - 0.5) * 4;
      if (e.mvt === "explose") {
        // Une gerbe par particule : centre au hasard à chaque cycle, étincelles qui s'écartent et retombent
        const cycle = Math.floor(t * e.v + r(2));
        const cx = 140 + hasard(i + cycle * 13, 21) * (W - 280), cy = 220 + hasard(i + cycle * 13, 22) * (H * 0.5);
        const c2 = e.couleurs[Math.floor(hasard(i + cycle * 13, 23) * e.couleurs.length)];
        for (let k = 0; k < 26; k++) {
          const an = k / 26 * 6.2832, d = p * (260 + hasard(k, i) * 80);
          eclat(g, cx + Math.cos(an) * d, cy + Math.sin(an) * d + p * p * 140, e.taille * (1 - p * 0.5), c2, Math.max(0, 1 - p * 1.1));
        }
        continue;
      }
      switch (e.forme) {
        case "eclat": eclat(g, x, y, taille, couleur, a); break;
        case "etoile": etoile(g, x, y, taille, couleur, a, rot * 0.3); break;
        case "coeur": coeur(g, x, y, taille, couleur, a * 0.9, Math.sin(t + i) * 0.3); break;
        case "confetti":
          g.save(); g.translate(x, y); g.rotate(rot); g.scale(1, Math.cos(t * 3 + i)); g.globalAlpha = a; g.fillStyle = couleur;
          g.fillRect(-taille / 2, -taille / 4, taille, taille / 2); g.restore(); break;
        case "flocon": g.globalAlpha = 0.85; g.fillStyle = couleur; g.beginPath(); g.arc(x, y, taille / 2, 0, 6.2832); g.fill(); break;
        case "bulle":
          g.globalAlpha = a * 0.8; g.strokeStyle = "rgba(255,255,255,.85)"; g.lineWidth = 3;
          g.beginPath(); g.arc(x, y, taille / 2, 0, 6.2832); g.stroke();
          g.fillStyle = "rgba(255,255,255,.55)"; g.beginPath(); g.arc(x - taille * 0.17, y - taille * 0.17, taille * 0.09, 0, 6.2832); g.fill(); break;
        case "petale":
          g.save(); g.translate(x, y); g.rotate(rot); g.globalAlpha = 0.9; g.fillStyle = couleur;
          g.beginPath(); g.ellipse(0, 0, taille / 2, taille / 4 * Math.abs(Math.cos(t * 2 + i)) + 4, 0, 0, 6.2832); g.fill(); g.restore(); break;
        case "bokeh": {
          const gr = g.createRadialGradient(x, y, 0, x, y, taille);
          gr.addColorStop(0, couleur); gr.addColorStop(1, "rgba(0,0,0,0)");
          g.globalAlpha = a; g.fillStyle = gr; g.beginPath(); g.arc(x, y, taille, 0, 6.2832); g.fill(); break;
        }
        case "emoji":
          g.globalAlpha = a; g.font = `${taille}px "Segoe UI Emoji","Apple Color Emoji","Noto Color Emoji",sans-serif`;
          g.textAlign = "center"; g.textBaseline = "middle";
          g.save(); g.translate(x, y); g.rotate(Math.sin(t * 1.3 + i) * 0.25);
          g.fillText(e.emojis[Math.floor(r(9) * e.emojis.length)], 0, 0); g.restore(); break;
      }
    }
    g.restore();
  }

  /** Aperçu animé dans un canvas (image de fond facultative). Renvoie une fonction d'arrêt. */
  function apercu(canvas, id, fond) {
    const g = canvas.getContext("2d");
    let fini = false;
    const t0 = performance.now();
    (function image() {
      if (fini) return;
      g.setTransform(1, 0, 0, 1, 0, 0);
      g.clearRect(0, 0, canvas.width, canvas.height);
      if (fond && fond.complete && fond.naturalWidth) g.drawImage(fond, 0, 0, canvas.width, canvas.height);
      g.scale(canvas.width / W, canvas.height / H);
      dessiner(g, id, (performance.now() - t0) / 1000);
      requestAnimationFrame(image);
    })();
    return () => { fini = true; };
  }

  window.VO360Effets = { liste: EFFETS, dessiner, apercu };
})();
