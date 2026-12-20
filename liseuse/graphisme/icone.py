# Génère les icônes de l'application (python3 graphisme/icone.py)
# ic_launcher = icône par défaut ; ic_icone1…8 = icônes au choix dans les réglages.
from PIL import Image, ImageDraw, ImageFont
import os

S = 1024
ICI = os.path.dirname(os.path.abspath(__file__))
RES = os.path.join(ICI, '..', 'res')

# (nom, haut du dégradé, bas du dégradé, pages, traits, signet, motif)
VARIANTES = [
    ('classique', (226, 112, 74), (150, 52, 62), (255, 250, 240), (181, 84, 58), (70, 120, 200), 'livre'),
    ('ocean', (52, 104, 168), (24, 58, 110), (245, 249, 255), (52, 104, 168), (240, 170, 60), 'livre'),
    ('foret', (66, 128, 88), (30, 78, 52), (247, 252, 244), (56, 110, 74), (220, 90, 70), 'livre'),
    ('lavande', (138, 110, 196), (92, 66, 150), (252, 249, 255), (120, 94, 180), (240, 190, 70), 'livre'),
    ('nuit', (44, 44, 52), (14, 14, 20), (236, 208, 140), (60, 52, 40), (190, 70, 60), 'livre'),
    ('papier', (250, 245, 232), (232, 222, 200), (181, 84, 58), (255, 250, 240), (60, 110, 190), 'livre-inverse'),
    ('monogramme', (196, 98, 66), (126, 52, 34), (255, 248, 236), None, None, 'lettre'),
    ('rose', (230, 120, 150), (180, 70, 110), (255, 250, 252), (200, 90, 128), (90, 160, 200), 'livre'),
]


def fond(haut, bas, arrondi=True):
    f = Image.new('RGBA', (S, S))
    d = ImageDraw.Draw(f)
    for y in range(S):
        t = y / S
        d.line([(0, y), (S, y)], fill=tuple(int(haut[k] + (bas[k] - haut[k]) * t) for k in range(3)) + (255,))
    # reflet doux en haut à gauche
    halo = Image.new('L', (S, S), 0)
    ImageDraw.Draw(halo).ellipse([-S * .35, -S * .45, S * .75, S * .55], fill=38)
    from PIL import ImageFilter
    halo = halo.filter(ImageFilter.GaussianBlur(S * .08))
    f = Image.composite(Image.new('RGBA', (S, S), (255, 255, 255, 255)), f, halo)
    if not arrondi:
        return f
    m = Image.new('L', (S, S), 0)
    ImageDraw.Draw(m).rounded_rectangle([0, 0, S - 1, S - 1], radius=230, fill=255)
    im = Image.new('RGBA', (S, S), (0, 0, 0, 0))
    im.paste(f, (0, 0), m)
    return im


def _bezier(p0, p1, p2, p3, n=60):
    return [tuple(((1 - t) ** 3) * p0[k] + 3 * ((1 - t) ** 2) * t * p1[k] + 3 * (1 - t) * t * t * p2[k] + t ** 3 * p3[k] for k in (0, 1))
            for t in (i / n for i in range(n + 1))]


def _quad(p0, p1, p2, n=30):
    return [tuple(((1 - t) ** 2) * p0[k] + 2 * (1 - t) * t * p1[k] + t * t * p2[k] for k in (0, 1)) for t in (i / n for i in range(n + 1))]


def livre(d, pages, traits, signet, Z=S):
    """Livre ouvert aux pages galbées, avec des lignes qui ondulent (« flow ») et un signet.
    Même dessin que l'animation d'ouverture (coordonnées d'un carré de 120 × 92)."""
    k = Z / 138
    ox, oy = Z / 2 - 60 * k, Z / 2 - 47 * k + Z * 0.02
    P = lambda x, y: (ox + x * k, oy + y * k)

    def page(sens, dy=0):
        m = lambda x, y: P(60 + sens * (x - 60), y + dy)
        haut = _bezier(m(60, 20), m(48, 12), m(30, 10), m(12, 14))
        bas = _bezier(m(12, 74), m(30, 70), m(48, 72), m(60, 80))
        return haut + bas
    for sens in (-1, 1):
        d.polygon(page(sens, 2.2), fill=(0, 0, 0, 60))
    for sens in (-1, 1):
        d.polygon(page(sens), fill=pages + (255,))
    l = max(2, int(k * 1.6))
    d.line([P(60, 20), P(60, 80)], fill=traits + (150,), width=l)
    e = int(k * 3.4)
    for x0, fin in ((21, 16), (67, 16)):
        for i, y in enumerate((29, 40, 51, 62)):
            dern = 10 if i == 3 else fin
            pts = _quad(P(x0, y), P(x0 + 4.5, y - 3.2), P(x0 + 9, y)) + _quad(P(x0 + 9, y), P(x0 + 13.5, y + 3.2), P(x0 + 18, y))[1:]
            if dern == 16:
                pts += _quad(P(x0 + 18, y), P(x0 + 22.5, y - 3.2), P(x0 + 27, y))[1:]
            else:
                pts += _quad(P(x0 + 18, y), P(x0 + 21, y - 2.2), P(x0 + 24, y - .8))[1:]
            d.line(pts, fill=traits + (235,), width=e, joint='curve')
            for p in (pts[0], pts[-1]):
                d.ellipse([p[0] - e / 2, p[1] - e / 2, p[0] + e / 2, p[1] + e / 2], fill=traits + (235,))
    if signet:
        d.polygon([P(91, 9), P(100, 9), P(100, 33), P(95.5, 29), P(91, 33)], fill=signet + (255,))


def lettre(d, couleur):
    police = None
    for chemin in ('/usr/share/fonts/truetype/dejavu/DejaVuSerif-Bold.ttf', '/usr/share/fonts/truetype/liberation/LiberationSerif-Bold.ttf'):
        if os.path.exists(chemin):
            police = ImageFont.truetype(chemin, 640)
            break
    if police is None:
        police = ImageFont.load_default()
    d.text((S // 2, S // 2 - 10), 'F', font=police, fill=couleur + (255,), anchor='mm')
    import math
    pts = [(S // 2 - 210 + x, S // 2 + 300 + 22 * math.sin(x / 420 * 2 * math.pi * 1.5)) for x in range(0, 421, 6)]
    d.line(pts, fill=couleur + (220,), width=22, joint='curve')


def motif(v):
    """Le dessin seul (livre ou lettre), sur fond transparent."""
    nom, haut, bas, pages, traits, signet, forme = v
    if forme == 'lettre':
        im = Image.new('RGBA', (S, S), (0, 0, 0, 0))
        lettre(ImageDraw.Draw(im), pages)
        return im
    grand = Image.new('RGBA', (S * 2, S * 2), (0, 0, 0, 0))
    livre(ImageDraw.Draw(grand), pages, traits, signet, Z=S * 2)
    return grand.resize((S, S), Image.LANCZOS)


def icone(v):
    """Icône classique (Android 7 et moins) : carré arrondi."""
    im = fond(v[1], v[2])
    m = motif(v)
    im.alpha_composite(m)
    return im


def premier_plan(v):
    """Icône adaptative : le dessin réduit pour tenir dans la zone sûre (cercle de 66 dp sur 108 dp)."""
    m = motif(v)
    k = 0.70
    petit = m.resize((int(S * k), int(S * k)), Image.LANCZOS)
    im = Image.new('RGBA', (S, S), (0, 0, 0, 0))
    o = (S - petit.width) // 2
    im.alpha_composite(petit, (o, o))
    return im


def monochrome(avant):
    """Silhouette pour les icônes à thème (Android 13+) : la forme du dessin, en une seule teinte."""
    a = avant.getchannel('A')
    im = Image.new('RGBA', avant.size, (255, 255, 255, 0))
    im.putalpha(a)
    return im


TAILLES = (('mdpi', 48), ('hdpi', 72), ('xhdpi', 96), ('xxhdpi', 144), ('xxxhdpi', 192))
ADAPTATIVES = (('mdpi', 108), ('hdpi', 162), ('xhdpi', 216), ('xxhdpi', 324), ('xxxhdpi', 432))

ANYDPI = os.path.join(RES, 'mipmap-anydpi-v26')
os.makedirs(ANYDPI, exist_ok=True)


def xml_adaptatif(nom):
    return f"""<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@mipmap/{nom}_fond" />
    <foreground android:drawable="@mipmap/{nom}_avant" />
    <monochrome android:drawable="@mipmap/{nom}_mono" />
</adaptive-icon>
"""


for i, v in enumerate(VARIANTES, 1):
    noms = ['ic_icone%d' % i] + (['ic_launcher'] if i == 1 else [])
    classique = icone(v)
    arriere = fond(v[1], v[2], arrondi=False)
    avant = premier_plan(v)
    mono = monochrome(avant)
    for dens, t in TAILLES:
        dos = os.path.join(RES, 'mipmap-' + dens)
        os.makedirs(dos, exist_ok=True)
        for nom in noms:
            classique.resize((t, t), Image.LANCZOS).save(os.path.join(dos, nom + '.png'))
    for dens, t in ADAPTATIVES:
        dos = os.path.join(RES, 'mipmap-' + dens)
        for nom in noms:
            arriere.resize((t, t), Image.LANCZOS).save(os.path.join(dos, nom + '_fond.png'))
            avant.resize((t, t), Image.LANCZOS).save(os.path.join(dos, nom + '_avant.png'))
            mono.resize((t, t), Image.LANCZOS).save(os.path.join(dos, nom + '_mono.png'))
    for nom in noms:
        open(os.path.join(ANYDPI, nom + '.xml'), 'w').write(xml_adaptatif(nom))
    if i == 1:
        classique.resize((512, 512), Image.LANCZOS).save(os.path.join(ICI, 'icone-512.png'))
        # aperçu : découpe ronde comme le ferait un lanceur
        apercu = arriere.copy()
        apercu.alpha_composite(avant)
        masque = Image.new('L', (S, S), 0)
        ImageDraw.Draw(masque).ellipse([0, 0, S - 1, S - 1], fill=255)
        rond = Image.new('RGBA', (S, S), (0, 0, 0, 0))
        rond.paste(apercu, (0, 0), masque)
        rond.resize((256, 256), Image.LANCZOS).save(os.path.join(ICI, 'apercu-rond.png'))
