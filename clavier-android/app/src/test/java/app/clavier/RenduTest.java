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
  @Test public void ecrans() throws Exception{
    Prefs.sp(c).edit().putString("theme","clair").putLong("majDate",System.currentTimeMillis()).putInt("majVersion",9).putString("majUrl","https://x").putString("majNotes","Nouveau design").commit();
    FrameLayout f=new FrameLayout(c); v.configure(Prefs.load(c),Disposition.lettres("azerty",false,true)); ((ViewGroup)v.getParent()).removeView(v); f.addView(v,new FrameLayout.LayoutParams(-1,-2)); Panneau pa=new Panneau(c,v.palette(),Prefs.load(c),null,false); f.addView(pa,new FrameLayout.LayoutParams(-1,-1)); f.measure(View.MeasureSpec.makeMeasureSpec(1179,View.MeasureSpec.EXACTLY),0); f.layout(0,0,1179,f.getMeasuredHeight()); idle(50); save(f,"p-panneau");
    for(String t:new String[]{"clair","aurore"}){ Prefs.sp(c).edit().putString("theme",t).commit();
    Activity a=Robolectric.buildActivity(Reglages.class).setup().get(); idle(100); ViewGroup s=(ViewGroup)((ViewGroup)a.findViewById(android.R.id.content)).getChildAt(0); View r=s.getChildAt(0); r.measure(View.MeasureSpec.makeMeasureSpec(1179,View.MeasureSpec.EXACTLY),0); r.layout(0,0,1179,r.getMeasuredHeight()); r.setBackgroundColor(v.palette().of(c,t).bg1); save(r,"r-"+t); a.finish(); }
  }
}
