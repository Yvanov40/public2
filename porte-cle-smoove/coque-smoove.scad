// Coque porte-clés pour le bloc Somfy Smoove (Origin io)
// À imprimer en TPU (souple, effet "silicone"), dos à plat sur le plateau.
// ⚠ Mesurez votre bloc au pied à coulisse et ajustez les 3 cotes ci-dessous.

bloc_l   = 50.0;   // largeur du bloc (mm)
bloc_h   = 50.0;   // hauteur du bloc (mm)
bloc_ep  = 10.0;   // épaisseur du bloc (mm)
jeu      = 0.3;    // jeu de chaque côté (TPU : 0.2 à 0.4)

paroi    = 2.0;    // épaisseur des parois
fond     = 1.6;    // épaisseur du dos
rebord   = 2.5;    // largeur du rebord avant qui retient le bloc
rayon    = 4.0;    // arrondi des coins du bloc

anneau_d   = 8.0;  // trou pour l'anneau porte-clés
anneau_ep  = 4.0;  // épaisseur de l'oreille
trou_prog  = true; // trou au dos pour atteindre le bouton PROG
trou_prog_d = 6;

$fn = 64;

L = bloc_l + 2*jeu;  H = bloc_h + 2*jeu;  E = bloc_ep + jeu;
Lo = L + 2*paroi;    Ho = H + 2*paroi;    Eo = E + fond + 1.2; // 1.2 = épaisseur du rebord avant

module carre_arrondi(l, h, e, r) {
  linear_extrude(e) offset(r) offset(-r) square([l, h], center = true);
}

difference() {
  union() {
    carre_arrondi(Lo, Ho, Eo, rayon + paroi);
    // oreille porte-clés en haut
    hull() {
      translate([0, Ho/2 - 2, 0]) cylinder(d = anneau_d + 8, h = anneau_ep);
      translate([0, Ho/2 + anneau_d/2 + 2, 0]) cylinder(d = anneau_d + 6, h = anneau_ep);
    }
  }
  // logement du bloc
  translate([0, 0, fond]) carre_arrondi(L, H, E, rayon);
  // ouverture avant (laisse ▲ / my / ▼ et le voyant accessibles)
  translate([0, 0, fond]) carre_arrondi(L - 2*rebord, H - 2*rebord, Eo, max(rayon - rebord, 1));
  // trou anneau
  translate([0, Ho/2 + anneau_d/2 + 2, -1]) cylinder(d = anneau_d, h = anneau_ep + 2);
  // trou PROG au dos
  if (trou_prog) translate([0, 0, -1]) cylinder(d = trou_prog_d, h = fond + 2);
}
