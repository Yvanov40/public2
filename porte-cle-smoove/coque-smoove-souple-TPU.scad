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

// Renfoncement au dos du bloc : 5,5 mm en pleine largeur à l'avant,
// puis 4,5 mm en retrait de 2 mm de chaque côté à l'arrière.
// La coque remplit ce renfoncement : il ne reste pas de vide sous les doigts.
avant_ep  = 5.5;   // épaisseur de la partie en pleine largeur
retrait   = 2.0;   // retrait de chaque côté de la partie arrière
rayon_dos = 2.0;   // arrondi des coins de la partie arrière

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
  // logement du bloc : partie arrière en retrait, puis partie avant en pleine largeur
  translate([0, 0, fond - 0.01])
    carre_arrondi(L - 2*retrait, H - 2*retrait, E - avant_ep + 0.02, rayon_dos);
  translate([0, 0, fond + bloc_ep - avant_ep]) carre_arrondi(L, H, avant_ep + jeu, rayon);
  // ouverture avant (laisse ▲ / my / ▼ et le voyant accessibles)
  translate([0, 0, fond]) carre_arrondi(L - 2*rebord, H - 2*rebord, Eo, max(rayon - rebord, 1));
  // trou anneau
  translate([0, Ho/2 + anneau_d/2 + 2, -1]) cylinder(d = anneau_d, h = anneau_ep + 2);
  // trou PROG au dos
  if (trou_prog) translate([0, 0, -1]) cylinder(d = trou_prog_d, h = fond + 2);
}
