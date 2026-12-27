package app.clavier;
import android.content.*; import android.os.*; import android.text.*; import android.view.*; import android.view.inputmethod.*; import android.widget.*;
import org.junit.*; import static org.junit.Assert.*; import org.junit.runner.*; import org.robolectric.*; import org.robolectric.shadows.*; import org.robolectric.util.ReflectionHelpers;
import java.io.*; import java.util.*; import java.util.concurrent.atomic.*;
/** Le vrai service, branché sur un vrai EditText, avec les annonces de curseur différées comme sur un téléphone. */
@RunWith(RobolectricTestRunner.class)
public class SaisieTest {
  ClavierService s; EditText e; InputConnection ic; ClavierView v; int[] sel={0,0}; EditorInfo ei; boolean lent;
  static Dico D;
  @Before public void init() throws Exception {
    s=Robolectric.setupService(Srv.class); e=new EditText(s); e.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
    e.setText("",TextView.BufferType.EDITABLE); ei=new EditorInfo(); ic=e.onCreateInputConnection(ei); Srv.ic=ic;
    Dico d=new Dico(); d.load(new InputStream[]{new FileInputStream("src/main/assets/fr.txt")},new int[]{0}); d.loadPairs(new FileInputStream("src/main/assets/paires.bin"));
    AtomicReference<Dico> r=ReflectionHelpers.getStaticField(ClavierService.class,"DICO"); r.set(d); D=d;
    Prefs.sp(s).edit().putBoolean("majAuto",false).putString("theme","sombre").commit();
    View root=s.onCreateInputView(); android.app.Activity a=Robolectric.buildActivity(android.app.Activity.class).setup().get(); a.setContentView(root,new ViewGroup.LayoutParams(-1,-2)); v=ReflectionHelpers.getField(s,"view"); s.onStartInputView(ei,false); lay(root);
  }
  View root; void lay(View r){ root=r; r.measure(View.MeasureSpec.makeMeasureSpec(1179,View.MeasureSpec.EXACTLY),0); r.layout(0,0,1179,r.getMeasuredHeight()); }
  void sync(){ int a=e.getSelectionStart(),b=e.getSelectionEnd(); if(a!=sel[0]||b!=sel[1]){ int cs=BaseInputConnection.getComposingSpanStart(e.getText()),ce=BaseInputConnection.getComposingSpanEnd(e.getText()); int os=sel[0],oe=sel[1]; sel[0]=a;sel[1]=b; s.onUpdateSelection(os,oe,a,b,cs,ce);} }
  void idle(int ms){ ShadowLooper.idleMainLooper(ms,java.util.concurrent.TimeUnit.MILLISECONDS); }
  Disposition.Key k(int code){ for(List<Disposition.Key> r:v.disposition().rows) for(Disposition.Key q:r) if(q.code==code) return q; throw new RuntimeException(""+code); }
  void ev(int a,float x,float y){ MotionEvent m=MotionEvent.obtain(0,SystemClock.uptimeMillis(),a,x,y,0); v.dispatchTouchEvent(m); m.recycle(); }
  void tap(int code){ lay(root); Disposition.Key q=k(code); ev(0,q.cx(),q.cy()); idle(30); ev(1,q.cx(),q.cy()); if(!lent) sync(); idle(30); }
  void type(String t){ for(char c:t.toCharArray()) tap(c); }
  void hold(int code){ lay(root); Disposition.Key q=k(code); ev(0,q.cx(),q.cy()); idle(500); ev(1,q.cx(),q.cy()); sync(); idle(30);}
  void glide(String w){ lay(root); float px=k(w.charAt(0)).cx(),py=k(w.charAt(0)).cy(); ev(0,px,py); for(char ch:w.substring(1).toCharArray()){ float x=k(ch).cx(),y=k(ch).cy(); for(int i=1;i<=8;i++){idle(8);ev(2,px+(x-px)*i/8,py+(y-py)*i/8);} px=x;py=y;} ev(1,px,py); sync(); idle(30);}
  float decale; void glisseDecale(String w){ lay(root); float u=v.keyW()*decale; List<Float> xs=new ArrayList<>(); float px=k(w.charAt(0)).cx()+u,py=k(w.charAt(0)).cy(); ev(0,px,py); for(char ch:w.substring(1).toCharArray()){ float x=k(ch).cx()+u,y=k(ch).cy(); for(int i=1;i<=8;i++){idle(8);ev(2,px+(x-px)*i/8,py+(y-py)*i/8);} px=x;py=y;} ev(1,px,py); sync(); idle(30);}
  String txt(){ return e.getText().toString(); }
  @Test public void corrige(){ type("ca etait "); assertEquals("Ça était ",txt()); }
  @Test public void annule(){ type("bonjoir "); assertEquals("Bonjour ",txt()); tap(Disposition.DEL); assertEquals("Bonjoir",txt()); }
  @Test public void doigtDecale(){ decale=0.4f; for(int i=0;i<4;i++) for(String w:"bonjour tout le monde merci beaucoup".split(" ")) glisseDecale(w); Swipe z=ReflectionHelpers.getField(s,"swipe"); assertTrue("biais "+z.bx,z.bx>0.15&&z.bx<0.5); assertEquals(0,z.by,0.1); type(". "); for(String w:"voyons avec le meme systeme".split(" ")) glisseDecale(w); assertTrue(txt(),txt().endsWith("Voyons avec le même système")); }
  @Test public void erreurPasApprise() throws Exception { double c=D.cost(D.indexOf("surestimé")),b=D.cost(D.indexOf("clavier")); glide("surestime"); type(" "); D.usedAuto("surestimé"); assertEquals(c,D.cost(D.indexOf("surestimé")),0.001);
    File f=File.createTempFile("appris",""); java.nio.file.Files.write(f.toPath(),"surestimé\t9\nmaison\t9\n".getBytes("UTF-8")); D.loadUser(f); assertEquals(c,D.cost(D.indexOf("surestimé")),0.001); D.used("surestimé",false); D.saveUser(f); double a=D.cost(D.indexOf("surestimé")); assertTrue(a<c); D.unused("surestimé"); D.loadUser(f); assertEquals(a,D.cost(D.indexOf("surestimé")),0.001); }
  @Test public void themeVerre(){ Window w=s.getWindow().getWindow(); type("oui "); Prefs.sp(s).edit().putString("theme","verre").commit(); idle(300); s.onStartInputView(ei,false); assertNotNull(w.getDecorView().getForeground()); assertTrue(w.getAttributes().width>0); s.onConfigureWindow(w,false,false); assertTrue(w.getAttributes().width>0); glide("bonjour"); assertTrue(txt(),txt().toLowerCase().contains("bonjour"));
    Prefs.sp(s).edit().putString("theme","sombre").commit(); idle(300); s.onStartInputView(ei,false); assertNull(w.getDecorView().getForeground()); assertEquals(-1,w.getAttributes().width); }
  @Test public void gesteRetreci(){ String[] m="bonjour tout le monde merci beaucoup pour votre message".split(" "); for(int t=0;t<4;t++) for(String w:m) glisseRetreci(w,0.85f); Swipe z=ReflectionHelpers.getField(s,"swipe"); assertTrue("ampleur "+z.ax,z.ax<0.97&&z.ax>0.75); type(". "); for(String w:"voyons avec le meme systeme".split(" ")) glisseRetreci(w,0.85f); assertTrue(txt(),txt().endsWith("Voyons avec le même système")); }
  void glisseRetreci(String w,float a){ lay(root); float gx=0,gy=0; int n=w.length(); for(char ch:w.toCharArray()){gx+=k(ch).cx()/n;gy+=k(ch).cy()/n;} float px=gx+(k(w.charAt(0)).cx()-gx)*a,py=gy+(k(w.charAt(0)).cy()-gy)*a; ev(0,px,py); for(char ch:w.substring(1).toCharArray()){ float x=gx+(k(ch).cx()-gx)*a,y=gy+(k(ch).cy()-gy)*a; for(int i=1;i<=8;i++){idle(8);ev(2,px+(x-px)*i/8,py+(y-py)*i/8);} px=x;py=y;} ev(1,px,py); sync(); idle(30); }
  @Test public void noteDictee(){ assertArrayEquals(new int[]{9,9},TestDictee.noter("je passe te chercher demain matin vers huit heures","Je passe te chercher demain matin, vers 8 heures.")); assertArrayEquals(new int[]{2,4},TestDictee.noter("tu peux venir demain","tu veux venir")); assertArrayEquals(new int[]{0,2},TestDictee.noter("bonjour toi","")); }
  @Test public void microEnHaut(){ s.onTool(Disposition.MIC); idle(50); Prefs q=Prefs.load(s); assertEquals("",q.dictEngine); assertNotNull(Dictee.nomMoteur(s,q)); org.robolectric.Robolectric.buildActivity(TestDictee.class).setup().get().finish(); }
  void t9On(){ Prefs.sp(s).edit().putBoolean("t9Mode",true).commit(); idle(50); assertEquals("t9",v.disposition().name); }
  void glideT9(String w){ lay(root); StringBuilder b=new StringBuilder(); for(char ch:Dico.norm(w).toCharArray()) b.append(Dico.T9.charAt(ch-'a')); String g=b.toString(); float px=k(g.charAt(0)).cx(),py=k(g.charAt(0)).cy(); ev(0,px,py); for(char ch:g.substring(1).toCharArray()){ float x=k(ch).cx(),y=k(ch).cy(); if(x==px&&y==py) continue; for(int i=1;i<=10;i++){idle(8);ev(2,px+(x-px)*i/10,py+(y-py)*i/10);} px=x;py=y;} ev(1,px,py); sync(); idle(30); }
  @Test public void t9Glisse(){ t9On(); for(String w:"bonjour tout le monde".split(" ")) glideT9(w); assertEquals("Bonjour tout le monde",txt()); tap('?'); assertEquals("Bonjour tout le monde?",txt()); glideT9("merci"); assertEquals("Bonjour tout le monde? Merci",txt()); tap(Disposition.DEL); assertEquals("Bonjour tout le monde? ",txt()); }
  @Test public void t9Melange(){ t9On(); glideT9("bonjour"); for(char c:"28".toCharArray()) tap(c); assertTrue(txt(),txt().matches("Bonjour [a-zà-ÿ]{2}")); tap(' '); glideT9("monde"); tap(' '); assertTrue(txt(),txt().matches("Bonjour [a-zà-ÿ]{2} monde ")); tap(Disposition.T9_PUNCT); assertTrue(txt(),txt().contains("monde")); }
  @Test public void t9Suivant(){ t9On(); glideT9("bonjour"); String a=txt(); tap(Disposition.T9_NEXT); assertNotEquals(a,txt()); glideT9("voiture"); assertTrue(txt(),txt().endsWith(" voiture")); }
  @Test public void espaceApresElision(){ glide("point"); glide("d"+"interrogation"); assertEquals("Point d'interrogation",txt()); type(" "); type("d' "); assertEquals("Point d'interrogation d'",txt()); glide("interrogation"); assertEquals("Point d'interrogation d'interrogation",txt()); }
  void glisses(String t){ for(String w:t.split(" ")) glide(w); }
  @Test public void phraseReparee() throws Exception { // on fait croire que le mot d'avant était mal lu : la suite le répare
    Phrase ph=ReflectionHelpers.getField(s,"phrase"); glide("je"); glide("suis"); glide("en"); Dico d=D; List<Dico.Cand> l=new ArrayList<>();
    ph.commencer(""); l.add(new Dico.Cand("bonne",d.indexOf("bonne"),0.3,4)); l.add(new Dico.Cand("bobine",d.indexOf("bobine"),0,4)); ph.marge=0; assertEquals(1,ph.ajouter(d,l).length);
    l.clear(); l.add(new Dico.Cand("nuit",d.indexOf("nuit"),0,4)); assertEquals("bonne nuit",String.join(" ",ph.ajouter(d,l))); }
  @Test public void phraseChangeEcran(){ glide("bonjour"); type(" "); glide("tout"); // l'écran suit quand une autre piste passe devant
    Phrase ph=ReflectionHelpers.getField(s,"phrase"); assertEquals("bonjour tout",String.join(" ",ph.affiche())); glide("le"); glide("monde"); glide("va"); glide("bien"); assertEquals("Bonjour tout le monde va bien",txt()); assertEquals(4,ph.affiche().length);
    tap(Disposition.DEL); assertEquals("Bonjour tout le monde va ",txt()); glide("bien"); assertEquals("Bonjour tout le monde va bien",txt()); type(". "); glide("merci"); assertEquals("Bonjour tout le monde va bien. Merci",txt()); }
  @Test public void phraseRemplace() throws Exception { glide("il"); glide("va"); type(" "); Phrase ph=ReflectionHelpers.getField(s,"phrase"); // « va » remplacé par force : majuscule et reste du texte intacts
    ph.commencer(""); Dico d=D; List<Dico.Cand> l=new ArrayList<>(); l.add(new Dico.Cand("il",d.indexOf("il"),0,4)); l.add(new Dico.Cand("elle",d.indexOf("elle"),0.0,4)); ph.marge=-99; ph.ajouter(d,l); ph.imposer("il"); assertEquals("il",ph.affiche()[0]);
    l.clear(); l.add(new Dico.Cand("va",d.indexOf("va"),0.2,4)); l.add(new Dico.Cand("vais",d.indexOf("vais"),0.2,4)); ph.ajouter(d,l); ph.imposer("va"); assertEquals("il va",String.join(" ",ph.affiche())); glide("bien"); assertEquals("Il va bien",txt()); }
  @Test public void phraseEcranModifie() throws Exception { type("ici "); glide("bobine"); type(" "); Phrase ph=ReflectionHelpers.getField(s,"phrase"); ph.commencer("ici "); Dico d=D; List<Dico.Cand> l=new ArrayList<>();
    l.add(new Dico.Cand("bobine",d.indexOf("bobine"),-9,4)); ph.ajouter(d,l); l.clear(); // piste « bonne » ajoutée derrière
    java.lang.reflect.Field fp=Phrase.class.getDeclaredField("pistes"); fp.setAccessible(true); List<Object> pi=(List<Object>)fp.get(ph); java.lang.reflect.Constructor<?> k=pi.get(0).getClass().getDeclaredConstructors()[0]; k.setAccessible(true); pi.add(k.newInstance(new String[]{"bonne"},0.5));
    glide("nuit"); assertEquals("Ici bonne nuit",txt()); type(" "); assertEquals("Ici bonne nuit ",txt()); }
  @Test public void swipe(){ glide("bonjour"); glide("tout"); glide("monde"); assertEquals("Bonjour tout monde",txt()); type("."); assertEquals("Bonjour tout monde.",txt()); glide("merci"); assertEquals("Bonjour tout monde. Merci",txt()); tap(Disposition.DEL); assertEquals("Bonjour tout monde. ",txt()); }
  @Test public void espaceAuto(){ glide("bonjour"); type("a"); assertEquals("Bonjour a",txt()); type(" "); glide("tout"); type(","); glide("merci"); type(" "); glide("monde"); assertEquals("Bonjour à tout, merci monde",txt()); hold('e'); assertEquals("Bonjour à tout, merci monde é",txt()); }
  @Test public void espaceAutoChiffres(){ glide("dans"); tap(Disposition.SYM); tap('5'); assertEquals("Dans 5",txt()); }
  @Test public void ponctuation(){ type("salut ,"); assertEquals("Salut, ",txt()); type("oui  "); assertEquals("Salut, oui. ",txt()); }
  @Test public void apostrophes(){ glide("cest"); glide("jai"); glide("dabord"); glide("aujourdhui"); assertEquals("C'est j'ai d'abord aujourd'hui",txt()); tap(Disposition.DEL); assertEquals("C'est j'ai d'abord ",txt()); }
  @Test public void apostrophesTapees(){ type("cest quil jai "); assertEquals("C'est qu'il j'ai ",txt()); type("peutetre "); assertEquals("C'est qu'il j'ai peut-être ",txt()); }
  @Test public void reprise(){ type("c'est "); tap(Disposition.DEL); tap(Disposition.DEL); type("t "); assertEquals("C'est ",txt()); }
  @Test public void messageReel(){ // vrai message d'essai, tapé vite sans se relire
    type("tu pzjw aussi met fre led majuscules et amzliorer la xorrectio'automatique regarde jai ecrit avec 'a xlrrexiton sans reprend ree la ");
    assertEquals("Tu peux aussi mettre les majuscules et améliorer la correction automatique regarde j'ai écrit avec la correction sans reprendre la ",txt()); }
  @Test public void majuscules(){ type("jean va a paris avec chloe et une pierre "); assertEquals("Jean va à Paris avec Chloé et une pierre ",txt()); glide("marseille"); glide("et"); glide("kevin"); assertEquals("Jean va à Paris avec Chloé et une pierre Marseille et Kevin",txt()); }
  @Test public void recolleAnnule(){ type("oui met fre "); assertEquals("Oui mettre ",txt()); tap(Disposition.DEL); assertEquals("Oui met fre",txt()); }
  @Test public void motsRespectes(){ type("on dit 'bonjour' et wesh mdr stp "); assertEquals("On dit 'bonjour' et wesh mdr stp ",txt()); tap(Disposition.SHIFT); type("zorglub "); assertEquals("On dit 'bonjour' et wesh mdr stp Zorglub ",txt()); }
  @Test public void contexte(){ type("il faudrait que ca corrigez les a peu pres "); assertEquals("Il faudrait que ça corrige les à peu près ",txt()); }
  @Test public void motSuivant(){ type("je sais pas ou est la voiture "); assertEquals("Je sais pas où est la voiture ",txt()); }
  @Test public void contexteAnnule(){ type("il faut que tu peut "); assertEquals("Il faut que tu peux ",txt()); tap(Disposition.DEL); assertEquals("Il faut que tu peut",txt()); type(" venir "); assertEquals("Il faut que tu peut venir ",txt()); }
  @Test public void glisseEnContexte(){ glide("il"); glide("faudrait"); glide("que"); glide("ca"); glide("corrige"); glide("les"); assertEquals("Il faudrait que ça corrige les",txt()); }
  @Test public void elision(){ type("j'aime l'eau "); assertEquals("J'aime l'eau ",txt()); }
  @Test public void rapide(){ // annonces de curseur en retard
    type("oui "); lent=true; tap('m'); s.onUpdateSelection(3,3,4,4,-1,-1); lent=true; tap('e'); tap('r'); lent=false; sel[0]=sel[1]=e.getSelectionStart(); type("ci "); assertEquals("Oui merci ",txt()); }
  @Test public void accent(){ type("zzk"); hold('e'); assertEquals("Zzké",txt()); }
  @Test public void repete(){ type("oui non peut"); Disposition.Key q=k(Disposition.DEL); ev(0,q.cx(),q.cy()); idle(2000); ev(1,q.cx(),q.cy()); assertEquals("",txt()); }
  @Test public void t9(){ Prefs.sp(s).edit().putBoolean("t9Mode",true).commit(); idle(50); assertEquals("t9",v.disposition().name); for(char c:"2665687".toCharArray()) tap(c); tap(' '); assertEquals("Bonjour ",txt()); }
  @Test public void panneau(){ hold(Disposition.SYM); idle(400); assertNotNull(ReflectionHelpers.getField(s,"panel")); Prefs.sp(s).edit().putString("theme","aurore").commit(); idle(400); assertEquals(2,((ViewGroup)root).getChildCount()); assertEquals("azerty",v.disposition().name); ReflectionHelpers.callInstanceMethod(s,"closePanel",ReflectionHelpers.ClassParameter.from(boolean.class,true)); idle(400); assertEquals(1,((ViewGroup)root).getChildCount()); type("oui"); assertEquals("Oui",txt()); }
  @Test public void curseurAilleurs(){ type("bonjour"); e.setSelection(2); sync(); type("x"); assertEquals("Boxnjour",txt()); }
  @Test public void maj() throws Exception {
    MiseAJour.Info i=MiseAJour.lire("{\"body\":\"notes\",\"assets\":[{\"name\":\"clavier-v9.apk\",\"digest\":\"sha256:ab\",\"browser_download_url\":\"https://x/9\"},{\"name\":\"clavier-v12.apk\",\"digest\":null,\"browser_download_url\":\"https://x/12\"},{\"name\":\"clavier.apk\",\"digest\":null,\"browser_download_url\":\"https://x\"}]}");
    assertEquals(12,i.version); assertEquals("https://x/12",i.url); assertEquals("",i.sha); assertEquals("notes",i.notes);
  }
  public static class Srv extends ClavierService { static InputConnection ic; @Override public InputConnection getCurrentInputConnection(){return ic;} }
  void ev2(int action,int idx,float x0,float y0,float x1,float y1){ long t=SystemClock.uptimeMillis(); MotionEvent.PointerProperties[] pp={new MotionEvent.PointerProperties(),new MotionEvent.PointerProperties()}; pp[0].id=0; pp[1].id=1; MotionEvent.PointerCoords[] pc={new MotionEvent.PointerCoords(),new MotionEvent.PointerCoords()}; pc[0].x=x0; pc[0].y=y0; pc[1].x=x1; pc[1].y=y1; MotionEvent m=MotionEvent.obtain(t,t,action|(idx<<8),2,pp,pc,0,0,1,1,0,0,0,0); v.dispatchTouchEvent(m); m.recycle(); }
  float[] sur(String w,float t){ float q=t*(w.length()-1); int i=Math.min(w.length()-2,(int)q); q-=i; return new float[]{k(w.charAt(i)).cx()*(1-q)+k(w.charAt(i+1)).cx()*q,k(w.charAt(i)).cy()*(1-q)+k(w.charAt(i+1)).cy()*q}; }
  /** Le second pouce part avant que le premier soit levé : les deux mots comptent. */
  @Test public void deuxPouces(){ type("oui "); lay(root); String a="merci",b="pour"; float[] p=sur(a,0); ev(0,p[0],p[1]); for(int i=1;i<=30;i++){ idle(8); p=sur(a,i/30f); ev(2,p[0],p[1]); } float[] q=sur(b,0); ev2(5,1,p[0],p[1],q[0],q[1]); for(int i=1;i<=30;i++){ idle(8); q=sur(b,i/30f); ev2(2,0,p[0],p[1],q[0],q[1]); } ev2(6,0,p[0],p[1],q[0],q[1]); long t=SystemClock.uptimeMillis(); MotionEvent.PointerProperties z=new MotionEvent.PointerProperties(); z.id=1; MotionEvent.PointerCoords c=new MotionEvent.PointerCoords(); c.x=q[0]; c.y=q[1]; MotionEvent m=MotionEvent.obtain(t,t,1,1,new MotionEvent.PointerProperties[]{z},new MotionEvent.PointerCoords[]{c},0,0,1,1,0,0,0,0); v.dispatchTouchEvent(m); m.recycle(); sync(); idle(30); assertEquals("Oui merci pour",txt().trim()); }
  @Test public void paumeIgnoree(){ lay(root); String a="merci"; float[] p=sur(a,0); ev(0,p[0],p[1]); for(int i=1;i<=30;i++){ idle(8); p=sur(a,i/30f); if(i==10) ev2(5,1,p[0],p[1],v.getWidth()-20,v.getHeight()-30); else if(i==16) ev2(6,1,p[0],p[1],v.getWidth()-20,v.getHeight()-30); else if(i<10||i>16) ev(2,p[0],p[1]); else ev2(2,0,p[0],p[1],v.getWidth()-20,v.getHeight()-30); } ev(1,p[0],p[1]); sync(); idle(30); assertEquals("Merci",txt()); }
  @Test public void largeur(){ lay(root); float w=v.keyW(); Prefs.sp(s).edit().putInt("largeur",70).commit(); idle(50); lay(root); assertEquals(0.7f,v.keyW()/w,0.02f); assertEquals(v.getWidth()/2f,(k('a').cx()+k('p').cx())/2,2f); for(String m:"bonjour tout le monde".split(" ")) glide(m); assertEquals("Bonjour tout le monde",txt()); }
  @Test public void sansMicroEnBas(){ for(java.util.List<Disposition.Key> r:Disposition.lettres("azerty",false,true).rows) for(Disposition.Key q:r) assertNotEquals(Disposition.MIC,q.code); }
}
