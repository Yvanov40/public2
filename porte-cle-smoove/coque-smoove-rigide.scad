// Rigid keychain case for the Somfy Smoove Origin io module
// The module slides in from the top (open side), like a card into a sleeve.
// Print in PETG or ASA (FDM) or PA12 (MJF), back flat on the bed.

bloc_l  = 50.0;   // module width (mm)
bloc_h  = 50.0;   // module height (mm)
bloc_ep = 10.0;   // module thickness (mm)
jeu     = 0.3;    // clearance per side (rigid: 0.25 to 0.4)

paroi   = 2.0;    // side wall thickness
fond    = 2.4;    // back thickness (the keyring tab has the same thickness)
levre   = 1.2;    // thickness of the front lip
rebord  = 2.5;    // width of the front lip over the edge of the module

bosse   = 0.5;    // retention bumps at the entrance (0 = none)
anneau_d = 6.0;   // keyring hole
rayon   = 4.0;
$fn = 64;

L  = bloc_l + 2*jeu;
E  = bloc_ep + 2*jeu;
Lo = L + 2*paroi;
Ho = bloc_h + jeu + paroi;          // closed at the bottom, open at the top
Eo = fond + E + levre;

module plaque(l, h, e, r) { linear_extrude(e) offset(r) offset(-r) square([l, h], center = true); }

// y=0: bottom of the case; y=Ho: opening
difference() {
  union() {
    translate([0, Ho/2, 0]) plaque(Lo, Ho, Eo, 2);
    // keyring tab, flat in the plane of the back (the module slides over it)
    hull() {
      translate([-8, Ho - 1, 0]) cube([16, 1, fond]);
      translate([0, Ho + anneau_d/2 + 2.5, 0]) cylinder(d = anneau_d + 6, h = fond);
    }
  }
  // slot for the module, open at the top
  translate([-L/2, paroi, fond]) cube([L, Ho, E]);
  // front window (lip on the left, right and bottom sides), open at the top
  translate([-(L/2 - rebord), paroi + rebord, fond]) cube([L - 2*rebord, Ho, Eo]);
  // keyring hole
  translate([0, Ho + anneau_d/2 + 2.5, -1]) cylinder(d = anneau_d, h = fond + 2);
}
// retention bumps on the inner side walls, near the entrance
if (bosse > 0) for (s = [-1, 1])
  intersection() {
    translate([s * L/2, Ho - 4, fond + E/2]) scale([bosse, 2.5, E/2 - 1]) sphere(1);
    translate([-L/2, 0, 0]) cube([L, Ho, Eo]);
  }
