# Coque porte-clés pour bloc Somfy Smoove Origin io

## Version rigide (recommandée si le TPU n'est pas proposé)
- `coque-smoove-rigide.stl` : fichier à envoyer pour l'impression
- `coque-smoove-rigide.scad` : fichier source modifiable (OpenSCAD, gratuit)
- Matière : **PETG** ou **ASA** (procédé FDM), ou **PA12** (procédé MJF)
- Le bloc se glisse par le haut, comme une carte dans un étui. Le dos est fermé et protège le circuit.
  Deux petites bosses à l'entrée empêchent le bloc de glisser.
- Suspendue par l'anneau, l'ouverture est en haut et le bloc repose au fond.

## Version souple
- `coque-smoove-souple-TPU.stl` / `.scad` : à imprimer en TPU 95A

## Cotes
Prévues pour un bloc de 50 × 50 × 10 mm, avec un jeu de 0,3 mm de chaque côté.
La version souple épouse le renfoncement du dos (5,5 mm en pleine largeur, puis 4,5 mm en retrait de 2 mm) : il ne reste pas de vide.
La version rigide ne le suit pas, pour rester compatible même si ce renfoncement varie un peu.
Si le bloc force trop ou flotte, modifiez `jeu` dans le fichier .scad et exportez un nouveau STL.
Pour la PROG ou le changement de pile, il suffit de sortir le bloc.
