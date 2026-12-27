package app.clavier;
import android.app.*; import android.content.*; import android.graphics.*; import android.os.*; import android.view.*; import android.widget.*;
import org.junit.*; import org.junit.runner.*; import org.robolectric.*; import org.robolectric.shadows.*;
import java.io.*; import java.util.*;
/** Dessine le clavier et les réglages dans tous leurs états : images dans build/captures. */
@RunWith(RobolectricTestRunner.class)
public class RenduTest {
  static final String OUT="build/captures/";
  Context c; ClavierView v; List<String> keys=new ArrayList<>();
  class L implements ClavierView.Listener {
    public void onKey(Disposition.Key k,float x,float y){keys.add(k.label);} public void onText(String s){keys.add("T:"+s);}
    public void onSwipe(float[] p,int n){keys.add("S");} public String onSwipeLive(float[] p,int n){return "bonjour";}
    public boolean onLongPress(Disposition.Key k){return false;} public void onCursor(int d){} public void onDeleteWords(int n){}
    public void onSuggestion(int i){keys.add("G"+i);} public void onTool(int t){keys.add("O"+t);} public void onStopDictation(){} }
  static void save(View v,String n) throws Exception{ Bitmap b=Bitmap.createBitmap(v.getWidth(),v.getHeight(),Bitmap.Config.ARGB_8888); v.draw(new Canvas(b)); new File(OUT).mkdirs(); try(FileOutputStream o=new FileOutputStream(OUT+n+".png")){b.compress(Bitmap.CompressFormat.PNG,100,o);} }
  static void idle(int ms){ ShadowLooper.idleMainLooper(ms, java.util.concurrent.TimeUnit.MILLISECONDS); }
  void put(){ v.measure(View.MeasureSpec.makeMeasureSpec(1179,View.MeasureSpec.EXACTLY),0); v.layout(0,0,1179,v.getMeasuredHeight()); }
  void ev(int a,float x,float y){ MotionEvent e=MotionEvent.obtain(0,SystemClock.uptimeMillis(),a,x,y,0); v.dispatchTouchEvent(e); e.recycle(); }
  Disposition.Key k(int code){ for(List<Disposition.Key> r:v.disposition().rows) for(Disposition.Key q:r) if(q.code==code) return q; throw new RuntimeException(""+code); }
  void settle(){ for(int i=0;i<40;i++){ idle(16); v.draw(new Canvas(Bitmap.createBitmap(10,10,Bitmap.Config.ARGB_8888))); } }
  @Before public void init(){ c=RuntimeEnvironment.getApplication(); c.setTheme(android.R.style.Theme_Material_NoActionBar); v=new ClavierView(c); v.setListener(new L()); Robolectric.buildActivity(Activity.class).setup().get().setContentView(v); }
  Prefs p(String t){ Prefs p=Prefs.load(c); p.theme=t; return p; }
  @Test public void themes() throws Exception{
    for(String t:Palette.IDS){ v.configure(p(t),Disposition.lettres("azerty",false,true)); put(); v.setShift(t.equals("clair")?1:0); v.setSuggestions(t.equals("ocean")||t.equals("clair")?Arrays.asList("bonjoir","bonjour","bonsoir"):null,1); settle(); save(v,"theme-"+t);} }
  @Test public void gestes() throws Exception{
    v.configure(p("aurore"),Disposition.lettres("azerty",false,true)); put(); settle();
    ev(0,k('b').cx(),k('b').cy()); idle(16); save(v,"g-press0"); idle(120); save(v,"g-press"); 
    String w="onjour"; float px=k('b').cx(),py=k('b').cy();
    for(char ch:w.toCharArray()){ float x=k(ch).cx(),y=k(ch).cy(); for(int i=1;i<=7;i++){ idle(9); ev(2,px+(x-px)*i/7,py+(y-py)*i/7);} px=x;py=y; }
    save(v,"g-swipe"); idle(150); ev(1,px,py); idle(80); save(v,"g-swipefin"); settle(); Assert.assertEquals("[S]",keys.toString()); keys.clear();
    for(int code:new int[]{'e','o','.'}){ ev(0,k(code).cx()+8,k(code).cy()); idle(330); idle(200); save(v,"g-alt"+(char)code); ev(1,k(code).cx()+8,k(code).cy()); settle(); }
    Assert.assertEquals("[T:é, T:ô, T:?]",keys.toString()); keys.clear();
    // deux pouces
    v.configure(p("clair"),Disposition.symboles(1)); put(); v.draw(new Canvas(Bitmap.createBitmap(1179,900,Bitmap.Config.ARGB_8888))); idle(110); save(v,"g-page"); settle(); save(v,"g-sym");
    v.configure(p("ocean"),Disposition.t9()); put(); settle(); save(v,"g-t9");
    Prefs q=p("sombre"); q.oneHand=true; v.configure(q,Disposition.lettres("azerty",true,true)); put(); settle(); save(v,"g-main");
    q=p("noir"); q.borders=false; q.bold=true; v.configure(q,Disposition.lettres("qwerty",false,true)); v.setBadge(true); put(); settle(); save(v,"g-plat");
    v.configure(p("braise"),Disposition.pave(false)); put(); settle(); save(v,"g-pave");
    v.configure(p("ocean"),Disposition.lettres("azerty",false,true)); put(); v.setDictation(true,"je serai là vers midi"); for(int i=0;i<20;i++){v.setRms(8);idle(16);v.draw(new Canvas(Bitmap.createBitmap(9,9,Bitmap.Config.ARGB_8888)));} save(v,"g-dictee");
  }
  @Test public void entrainement() throws Exception{
    Prefs.sp(c).edit().putString("theme","verre").commit(); Entrainement a=Robolectric.buildActivity(Entrainement.class).setup().get(); idle(100); ViewGroup page=(ViewGroup)((ViewGroup)a.findViewById(android.R.id.content)).getChildAt(0);
    page.measure(View.MeasureSpec.makeMeasureSpec(1179,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(2300,View.MeasureSpec.EXACTLY)); page.layout(0,0,1179,2300); v=(ClavierView)page.getChildAt(1); settle(); save(page,"t-debut");
    int n=0; for(String s:Entrainement.PHRASES) for(String w:s.split(" ")){ w=Dico.norm(w); if(w.length()<2) continue; float d=v.keyW()*0.25f,px=k(w.charAt(0)).cx()+d,py=k(w.charAt(0)).cy(); ev(0,px,py); for(char ch:w.substring(1).toCharArray()){ float x=k(ch).cx()+d,y=k(ch).cy(); for(int i=1;i<=6;i++){ idle(8); ev(2,px+(x-px)*i/6,py+(y-py)*i/6);} px=x;py=y;} ev(1,px,py); idle(20); n++; }
    String[] l=a.texte().split("\n"); Assert.assertEquals(n+1,l.length); Assert.assertTrue(l[1],l[1].startsWith("je\t")); Swipe z=new Swipe(); z.geste(a.getSharedPreferences("geste",0).getString(Swipe.MEMOIRE+"abc",null)); Assert.assertTrue("biais "+z.bx,z.bx>0.09&&z.bx<0.27); page.measure(View.MeasureSpec.makeMeasureSpec(1179,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(2300,View.MeasureSpec.EXACTLY)); page.layout(0,0,1179,2300); idle(50); save(page,"t-fin"); System.out.println("TRACES "+a.texte().length()+" car. "+l[1]); a.finish(); }
  /** Le thème Verre devant une image claire puis sombre. */
  @Test public void verre() throws Exception{
    float dp=c.getResources().getDisplayMetrics().density; ((ViewGroup)v.getParent()).removeView(v);
    for(int k=0;k<3;k++){ v.configure(p("verre"),Disposition.lettres("azerty",false,true)); v.setSuggestions(k==1?Arrays.asList("bonjoir","bonjour","bonsoir"):null,1); put(); settle(); int w=1179,h=v.getHeight(); if(k==2){ ev(0,k('t').cx(),k('t').cy()); idle(60);} 
      Bitmap b=Bitmap.createBitmap(w+60,h+90,Bitmap.Config.ARGB_8888); Canvas q=new Canvas(b); Paint f=new Paint(); f.setShader(new LinearGradient(0,0,w,h,k==1?new int[]{0xFFFFFFFF,0xFFE8EEF8,0xFFFFFFFF}:new int[]{0xFF8A8A88,0xFF101440,0xFF2A1610},null,Shader.TileMode.CLAMP)); q.drawPaint(f); q.translate(30,60);
      Vitre.Fond a=new Vitre.Fond(dp,.6f); a.setBounds(0,0,w,h); a.draw(q); v.draw(q); Vitre.Reflet r=new Vitre.Reflet(dp,true); r.setBounds(0,0,w,h); float t0=r.place(); r.draw(q.getClass()==null?null:new Canvas(Bitmap.createBitmap(9,9,Bitmap.Config.ARGB_8888))); for(int i=0;i<k*60;i++){ idle(32); r.draw(new Canvas(Bitmap.createBitmap(9,9,Bitmap.Config.ARGB_8888))); } if(k>0) Assert.assertTrue(r.place()>t0+0.15f); if(k==2) r.toucher(); r.draw(q);
      new File(OUT).mkdirs(); try(FileOutputStream o=new FileOutputStream(OUT+"v-"+k+".png")){ b.compress(Bitmap.CompressFormat.PNG,100,o);} if(k==2) ev(1,k('t').cx(),k('t').cy()); } }
  /** Sans activité, la lumière s'arrête et ne redemande plus d'image. */
  @Test public void refletVeille(){ Vitre.Reflet r=new Vitre.Reflet(3,true); int[] demandes={0}; r.setCallback(new android.graphics.drawable.Drawable.Callback(){ public void invalidateDrawable(android.graphics.drawable.Drawable d){} public void scheduleDrawable(android.graphics.drawable.Drawable d,Runnable x,long w){demandes[0]++;} public void unscheduleDrawable(android.graphics.drawable.Drawable d,Runnable x){} });
    r.setBounds(0,0,1000,700); Canvas q=new Canvas(Bitmap.createBitmap(9,9,Bitmap.Config.ARGB_8888)); for(int i=0;i<900;i++){ idle(32); r.draw(q); r.run(); } int n=demandes[0]; float t=r.place(); for(int i=0;i<50;i++){ idle(32); r.draw(q); r.run(); } Assert.assertEquals(n,demandes[0]); Assert.assertEquals(t,r.place(),0.01f); r.toucher(); r.draw(q); Assert.assertTrue(demandes[0]>n); }
  @Test public void ecrans() throws Exception{
    Prefs.sp(c).edit().putString("theme","clair").putLong("majDate",System.currentTimeMillis()).putInt("majVersion",9).putString("majUrl","https://x").putString("majNotes","Nouveau design").commit();
    FrameLayout f=new FrameLayout(c); v.configure(Prefs.load(c),Disposition.lettres("azerty",false,true)); ((ViewGroup)v.getParent()).removeView(v); f.addView(v,new FrameLayout.LayoutParams(-1,-2)); Panneau pa=new Panneau(c,v.palette(),Prefs.load(c),null,false); f.addView(pa,new FrameLayout.LayoutParams(-1,-1)); f.measure(View.MeasureSpec.makeMeasureSpec(1179,View.MeasureSpec.EXACTLY),0); f.layout(0,0,1179,f.getMeasuredHeight()); idle(50); save(f,"p-panneau"); f.removeView(pa); Prefs sans=Prefs.load(c); sans.anim=false; Emojis em=new Emojis(c,v.palette(),sans,null); f.addView(em,new FrameLayout.LayoutParams(-1,-1)); for(int o=0;o<2;o++){ em.montrer(o); f.measure(View.MeasureSpec.makeMeasureSpec(1179,View.MeasureSpec.EXACTLY),0); f.layout(0,0,1179,f.getMeasuredHeight()); idle(400); save(f,"p-smileys"+o); } f.removeView(em); Presse pr=new Presse(c); android.content.ClipboardManager cm=c.getSystemService(android.content.ClipboardManager.class); for(String x:new String[]{"12 rue des Lilas, 69003 Lyon","https://exemple.fr/une/page/assez/longue?avec=des&choses=dedans","On se retrouve devant la gare à midi, je t'appelle en arrivant. Pense à prendre les billets et ton chargeur, le trajet est long."}){ cm.setPrimaryClip(android.content.ClipData.newPlainText("",x)); pr.noter(); } Bitmap ph=Bitmap.createBitmap(600,400,Bitmap.Config.ARGB_8888); ph.eraseColor(0xFF3A86C8); new Canvas(ph).drawCircle(300,200,120,new Paint(){{setColor(0xFFFFC857);}}); File pf=new File(c.getCacheDir(),"x.png"); try(FileOutputStream o=new FileOutputStream(pf)){ ph.compress(Bitmap.CompressFormat.PNG,100,o); } ByteArrayOutputStream bo=new ByteArrayOutputStream(); ph.compress(Bitmap.CompressFormat.PNG,100,bo); android.net.Uri pu=android.net.Uri.parse("content://photos/9"); org.robolectric.Shadows.shadowOf(c.getContentResolver()).registerInputStream(pu,new ByteArrayInputStream(bo.toByteArray())); cm.setPrimaryClip(new android.content.ClipData(new android.content.ClipDescription("",new String[]{"image/png"}),new android.content.ClipData.Item(pu))); pr.noter(); for(int i=0;i<100&&pr.liste().size()<4;i++){ Thread.sleep(20); idle(20); } pr.epingler(pr.liste().get(3)); Copies co=new Copies(c,v.palette(),sans,pr,null); f.addView(co,new FrameLayout.LayoutParams(-1,-1)); for(int i=0;i<3;i++){ f.measure(View.MeasureSpec.makeMeasureSpec(1179,View.MeasureSpec.EXACTLY),0); f.layout(0,0,1179,f.getMeasuredHeight()); Thread.sleep(300); idle(100); } save(f,"p-copies"); { Bitmap z=Bitmap.createBitmap(f.getWidth(),f.getHeight(),Bitmap.Config.ARGB_8888); f.draw(new Canvas(z)); boolean bleu=false; for(int x=0;x<z.getWidth()&&!bleu;x+=9) for(int y=0;y<z.getHeight();y+=9) if(z.getPixel(x,y)==0xFF3A86C8){ bleu=true; break; } Assert.assertTrue("vignette",bleu); } f.removeView(co);
    for(String t:new String[]{"clair","aurore"}){ Prefs.sp(c).edit().putString("theme",t).commit();
    Activity a=Robolectric.buildActivity(Reglages.class).setup().get(); idle(100); ViewGroup s=(ViewGroup)((ViewGroup)a.findViewById(android.R.id.content)).getChildAt(0); View r=s.getChildAt(0); r.measure(View.MeasureSpec.makeMeasureSpec(1179,View.MeasureSpec.EXACTLY),0); r.layout(0,0,1179,r.getMeasuredHeight()); r.setBackgroundColor(v.palette().of(c,t).bg1); save(r,"r-"+t); a.finish(); }
  }
}
