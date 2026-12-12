package tj.umed.note2camera;
import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import org.json.*;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Camera;
import android.media.ExifInterface;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@SuppressWarnings("deprecation")
public class MainActivity extends Activity implements TextureView.SurfaceTextureListener {
    private static final int BG=0xff101010, FG=0xffeeeeee, ACCENT=0xffffd37a;
    private static final String[] NAMES={"Оригинал","Мягкий","Тёплый","Холодный","Яркий","Плёнка","Ч/Б","Cinema","Vintage","Natural","Portrait","Night","Matte"};
    // brightness, contrast, saturation, warmth, tint, tone, highlights, shadows, fade, grain, denoise, sharpness, vignette
    private static final String[] PARAM={"Яркость","Контраст","Насыщенность","Теплота","Оттенок","Тон","Света","Тени","Выцветание","Зерно","Шумоподавление","Резкость","Виньетка"};
    private static final int[][] STYLES={
      {0,0,0,0,0,0,0,0,0,0,0,0,0},
      {3,-18,-18,0,0,5,-8,12,5,0,10,0,0},
      {0,4,5,32,2,0,-5,5,0,0,0,0,0},
      {0,5,-8,-32,0,0,-4,0,0,0,0,0,0},
      {0,12,25,0,0,0,-5,0,0,0,0,8,0},
      {0,10,-25,18,3,-4,-15,8,15,24,0,0,15},
      {0,20,-100,0,0,0,-10,-5,0,12,0,0,10},
      {-3,15,-24,-8,-8,-5,-25,12,8,8,0,0,25},
      {2,-12,-35,28,9,5,-20,15,25,32,0,0,20},
      {0,-4,-5,0,0,0,-10,5,0,0,8,0,0},
      {4,-10,-8,8,4,8,-15,10,2,0,22,0,8},
      {2,8,-12,-5,0,0,-25,16,0,0,45,8,0},
      {0,-18,-18,5,0,6,-20,10,35,6,0,0,0}
    };
    private int[] values=STYLES[0].clone();
    private String customName=null;
    private LinearLayout presetStrip, editor;
    private TextView editToggle, valueLabel, parameterLabel;
    private SeekBar slider;
    private int parameter=0;
    private boolean syncing=false;
    private final ArrayList<TextView> customChips=new ArrayList<>();
    private final LinkedHashMap<String,int[]> customs=new LinkedHashMap<>();
    private TextureView texture;
    private FrameLayout viewfinder;
    private TextView status, shutter, flash, flip, gallery, focusMark;
    private TextView[] chips;
    private Camera camera;
    private int cameraId=0, style=0, deviceAngle=0, previewW=640, previewH=480, flashIndex=0;
    private final String[] flashModes={Camera.Parameters.FLASH_MODE_OFF,Camera.Parameters.FLASH_MODE_AUTO,Camera.Parameters.FLASH_MODE_ON};
    private boolean resumed=false, busy=false, preview=false;
    private boolean permissionRequested=false;
    private Uri lastUri;
    private OrientationEventListener orientation;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();

    private int dp(float v){return (int)(v*getResources().getDisplayMetrics().density+.5f);}
    private GradientDrawable shape(int color,int radius,int stroke){ GradientDrawable d=new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(radius)); if(stroke!=0)d.setStroke(dp(1),stroke); return d; }
    private TextView button(String text,int size){TextView t=new TextView(this);t.setText(text);t.setTextColor(FG);t.setTextSize(size);t.setGravity(Gravity.CENTER);t.setPadding(dp(12),0,dp(12),0);t.setBackground(shape(0xff242424,18,0));return t;}
    @Override public void onCreate(Bundle b){super.onCreate(b); getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);
        style=getPreferences(0).getInt("style",0); if(style<0||style>=NAMES.length)style=0;
        loadCustoms(); values=STYLES[style].clone(); customName=getPreferences(0).getString("activeCustom",null);
        if(customName!=null&&!customs.containsKey(customName))customName=null;
        if(customName!=null)values=customs.get(customName).clone();
        try{JSONArray a=new JSONArray(getPreferences(0).getString("activeValues","[]")); if(a.length()==PARAM.length) values=readValues(a);}catch(Exception ignored){}
        for(int i=0;i<Camera.getNumberOfCameras();i++){Camera.CameraInfo inf=new Camera.CameraInfo(); Camera.getCameraInfo(i,inf); if(inf.facing==Camera.CameraInfo.CAMERA_FACING_BACK){cameraId=i;break;}}
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(BG);setContentView(root);
        LinearLayout top=new LinearLayout(this);top.setGravity(Gravity.CENTER_VERTICAL);top.setPadding(dp(12),dp(6),dp(12),dp(6));
        TextView title=new TextView(this);title.setText("NOTE CAMERA");title.setTextColor(FG);title.setTextSize(15);title.setTypeface(null,Typeface.BOLD);title.setGravity(Gravity.CENTER_VERTICAL);top.addView(title,new LinearLayout.LayoutParams(0,dp(44),1));
        editToggle=button("Стиль",12);top.addView(editToggle,new LinearLayout.LayoutParams(dp(70),dp(40)));editToggle.setOnClickListener(v->{boolean show=editor.getVisibility()!=View.VISIBLE;editor.setVisibility(show?View.VISIBLE:View.GONE);editToggle.setText(show?"Готово":"Стиль");});
        flash=button("Всп. выкл",12);top.addView(flash,new LinearLayout.LayoutParams(dp(90),dp(40)));flash.setOnClickListener(v->cycleFlash());root.addView(top);
        viewfinder=new FrameLayout(this);viewfinder.setBackgroundColor(Color.BLACK);root.addView(viewfinder,new LinearLayout.LayoutParams(-1,0,1));
        texture=new TextureView(this);texture.setSurfaceTextureListener(this);viewfinder.addView(texture,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));viewfinder.addOnLayoutChangeListener((v,l,t,r,bt,ol,ot,or,ob)->fitPreview());texture.setOnTouchListener((v,e)->{if(e.getAction()==MotionEvent.ACTION_UP){focus(e.getX(),e.getY());return true;}return true;});
        focusMark=new TextView(this);focusMark.setBackground(shape(Color.TRANSPARENT,6,ACCENT));focusMark.setVisibility(View.INVISIBLE);viewfinder.addView(focusMark,new FrameLayout.LayoutParams(dp(54),dp(54)));
        status=new TextView(this);status.setGravity(Gravity.CENTER);status.setTextColor(0xffaaaaaa);status.setTextSize(12);status.setText("Запуск камеры");root.addView(status,new LinearLayout.LayoutParams(-1,dp(32)));
        HorizontalScrollView scroll=new HorizontalScrollView(this);scroll.setHorizontalScrollBarEnabled(false);LinearLayout strip=new LinearLayout(this);strip.setPadding(dp(12),0,dp(12),0);scroll.addView(strip);presetStrip=strip;chips=new TextView[NAMES.length];
        for(int i=0;i<NAMES.length;i++){final int n=i;TextView chip=button(NAMES[i],13);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,dp(42));lp.rightMargin=dp(6);strip.addView(chip,lp);chips[i]=chip;chip.setOnClickListener(v->{style=n;customName=null;values=STYLES[n].clone();persistActive();syncEditor();applyStyle();});}
        refreshCustomChips();root.addView(scroll,new LinearLayout.LayoutParams(-1,dp(50)));
        createEditor(root);
        LinearLayout bottom=new LinearLayout(this);bottom.setGravity(Gravity.CENTER);bottom.setPadding(dp(12),dp(8),dp(12),dp(12));gallery=button("Фото",13);bottom.addView(gallery,new LinearLayout.LayoutParams(0,dp(48),1));gallery.setOnClickListener(v->openGallery());
        shutter=button("",20);GradientDrawable ring=shape(FG,100,0);ring.setStroke(dp(4),0xff777777);shutter.setBackground(ring);LinearLayout.LayoutParams slp=new LinearLayout.LayoutParams(dp(66),dp(66));slp.leftMargin=dp(26);slp.rightMargin=dp(26);bottom.addView(shutter,slp);shutter.setContentDescription("Снять фото");shutter.setOnClickListener(v->capture());
        flip=button("Камера",13);bottom.addView(flip,new LinearLayout.LayoutParams(0,dp(48),1));flip.setOnClickListener(v->switchCamera());root.addView(bottom);applyStyle();
        orientation=new OrientationEventListener(this){@Override public void onOrientationChanged(int a){if(a==ORIENTATION_UNKNOWN)return;deviceAngle=((a+45)/90*90)%360;}};
    }
    private boolean hasPermissions(){return Build.VERSION.SDK_INT<23||(checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED&&(Build.VERSION.SDK_INT>28||checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)==PackageManager.PERMISSION_GRANTED));}
    @Override protected void onResume(){super.onResume();resumed=true;orientation.enable();if(!hasPermissions()&&!permissionRequested&&Build.VERSION.SDK_INT>=23){permissionRequested=true;requestPermissions(Build.VERSION.SDK_INT<=28?new String[]{Manifest.permission.CAMERA,Manifest.permission.WRITE_EXTERNAL_STORAGE}:new String[]{Manifest.permission.CAMERA},1);}else startCamera();}
    @Override protected void onPause(){resumed=false;orientation.disable();closeCamera();super.onPause();}
    @Override protected void onDestroy(){worker.shutdown();super.onDestroy();}
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){super.onRequestPermissionsResult(r,p,g);if(hasPermissions())startCamera();else status.setText("Разрешите камеру и запись фото в настройках");}
    @Override public void onSurfaceTextureAvailable(SurfaceTexture s,int w,int h){startCamera();}
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture s,int w,int h){}
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture s){closeCamera();return true;}
    @Override public void onSurfaceTextureUpdated(SurfaceTexture s){}
    private void startCamera(){if(!resumed||!hasPermissions()||!texture.isAvailable()||camera!=null)return;try{camera=Camera.open(cameraId); Camera.Parameters p=camera.getParameters();
        Camera.Size pic=null;for(Camera.Size s:p.getSupportedPictureSizes()){if(pic==null||(long)s.width*s.height>(long)pic.width*pic.height)pic=s;}if(pic!=null)p.setPictureSize(pic.width,pic.height);
        float ratio=pic==null?4f/3:((float)pic.width/pic.height);Camera.Size chosen=null;double best=Double.MAX_VALUE;
        for(Camera.Size s:p.getSupportedPreviewSizes()){double score=Math.abs((float)s.width/s.height-ratio)*10+Math.abs(s.width-800)/800.0+(s.width>1280?4:0);if(score<best){chosen=s;best=score;}}
        if(chosen!=null){p.setPreviewSize(chosen.width,chosen.height);previewW=chosen.width;previewH=chosen.height;}
        p.setJpegQuality(95);List<String> modes=p.getSupportedFocusModes();if(modes!=null){if(modes.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE))p.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);else if(modes.contains(Camera.Parameters.FOCUS_MODE_AUTO))p.setFocusMode(Camera.Parameters.FOCUS_MODE_AUTO);}
        List<String> fm=p.getSupportedFlashModes();flashIndex=0;if(fm!=null&&fm.contains(flashModes[0]))p.setFlashMode(flashModes[0]);camera.setParameters(p);Camera.CameraInfo info=new Camera.CameraInfo();Camera.getCameraInfo(cameraId,info);int angle=info.facing==Camera.CameraInfo.CAMERA_FACING_FRONT?(360-info.orientation)%360:info.orientation;camera.setDisplayOrientation(angle);texture.getSurfaceTexture().setDefaultBufferSize(previewW,previewH);camera.setPreviewTexture(texture.getSurfaceTexture());camera.startPreview();preview=true;fitPreview();applyStyle();flash.setEnabled(fm!=null&&fm.size()>1);flash.setAlpha(flash.isEnabled()?1f:.35f);flash.setText("Всп. выкл");Camera.Size size=camera.getParameters().getPictureSize();status.setText(String.format(Locale.US,"%.1f МП  ·  JPEG",size.width*size.height/1000000.0));
        }catch(Exception e){closeCamera();status.setText("Ошибка камеры: "+e.getClass().getSimpleName());}}
    private void fitPreview(){if(viewfinder==null||texture==null)return;int w=viewfinder.getWidth(),h=viewfinder.getHeight();if(w<=0||h<=0)return;Camera.CameraInfo info=new Camera.CameraInfo();try{Camera.getCameraInfo(cameraId,info);}catch(Exception ignored){return;}float r=info.orientation%180==0?(float)previewW/previewH:(float)previewH/previewW;int tw=w,th=Math.round(w/r);if(th>h){th=h;tw=Math.round(h*r);}FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)texture.getLayoutParams();if(lp.width!=tw||lp.height!=th){lp.width=tw;lp.height=th;lp.gravity=Gravity.CENTER;texture.setLayoutParams(lp);}}
    private void closeCamera(){preview=false; if(camera!=null){try{camera.stopPreview();}catch(Exception ignored){}try{camera.release();}catch(Exception ignored){}camera=null;}}
    private void switchCamera(){if(busy||Camera.getNumberOfCameras()<2)return;closeCamera();cameraId=(cameraId+1)%Camera.getNumberOfCameras();startCamera();}
    private void cycleFlash(){if(camera==null||busy)return;try{Camera.Parameters p=camera.getParameters();List<String> modes=p.getSupportedFlashModes();if(modes==null)return;for(int i=1;i<=3;i++){int n=(flashIndex+i)%3;if(modes.contains(flashModes[n])){p.setFlashMode(flashModes[n]);camera.setParameters(p);flashIndex=n;flash.setText(new String[]{"Всп. выкл","Всп. авто","Всп. вкл"}[n]);break;}}}catch(Exception ignored){}}
    private void focus(float x,float y){if(camera==null||busy||!preview)return;FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)focusMark.getLayoutParams();lp.gravity=Gravity.TOP|Gravity.LEFT;lp.leftMargin=Math.round(texture.getLeft()+x-dp(27));lp.topMargin=Math.round(texture.getTop()+y-dp(27));focusMark.setLayoutParams(lp);focusMark.setVisibility(View.VISIBLE);ui.postDelayed(()->focusMark.setVisibility(View.INVISIBLE),1000);try{camera.cancelAutoFocus();Camera.Parameters p=camera.getParameters();List<String> modes=p.getSupportedFocusModes();if(modes==null||!modes.contains(Camera.Parameters.FOCUS_MODE_AUTO))return;p.setFocusMode(Camera.Parameters.FOCUS_MODE_AUTO);if(p.getMaxNumFocusAreas()>0){Camera.CameraInfo info=new Camera.CameraInfo();Camera.getCameraInfo(cameraId,info);float a=x/texture.getWidth()*2000-1000,b=y/texture.getHeight()*2000-1000;if(info.facing==Camera.CameraInfo.CAMERA_FACING_FRONT)a=-a;double rad=Math.toRadians(info.facing==Camera.CameraInfo.CAMERA_FACING_FRONT?(360-info.orientation)%360:info.orientation);int cx=(int)(Math.cos(rad)*a+Math.sin(rad)*b),cy=(int)(-Math.sin(rad)*a+Math.cos(rad)*b);cx=Math.max(-850,Math.min(850,cx));cy=Math.max(-850,Math.min(850,cy));p.setFocusAreas(Collections.singletonList(new Camera.Area(new Rect(cx-150,cy-150,cx+150,cy+150),1000)));}camera.setParameters(p);camera.autoFocus((ok,c)->{});}catch(Exception ignored){}}
    private static int bounded(int n,int v){return Math.max(n>=8?0:-100,Math.min(100,v));}
    private static int[] readValues(JSONArray a){int[] result=new int[PARAM.length];for(int i=0;i<result.length;i++)result[i]=bounded(i,a.optInt(i,0));return result;}
    private static JSONArray array(int[] a){JSONArray out=new JSONArray();for(int v:a)out.put(v);return out;}
    private void loadCustoms(){try{JSONObject o=new JSONObject(getPreferences(0).getString("customs","{}"));Iterator<String> keys=o.keys();while(keys.hasNext()){String k=keys.next();JSONArray a=o.optJSONArray(k);if(a!=null)customs.put(k,readValues(a));}}catch(Exception ignored){}}
    private void persistCustoms(){JSONObject o=new JSONObject();for(Map.Entry<String,int[]> e:customs.entrySet()){try{o.put(e.getKey(),array(e.getValue()));}catch(Exception ignored){}}getPreferences(0).edit().putString("customs",o.toString()).apply();}
    private void persistActive(){SharedPreferences.Editor e=getPreferences(0).edit().putInt("style",style).putString("activeValues",array(values).toString());if(customName==null)e.remove("activeCustom");else e.putString("activeCustom",customName);e.apply();}
    private void refreshCustomChips(){for(TextView t:customChips)presetStrip.removeView(t);customChips.clear();for(String name:customs.keySet()){TextView t=button(name,13);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,dp(42));lp.rightMargin=dp(6);presetStrip.addView(t,lp);customChips.add(t);t.setOnClickListener(v->{customName=name;values=customs.get(name).clone();persistActive();syncEditor();applyStyle();});t.setOnLongClickListener(v->{new AlertDialog.Builder(this).setTitle(name).setItems(new String[]{"Перезаписать текущими настройками","Удалить"},(d,i)->{if(i==0){customs.put(name,values.clone());customName=name;}else{customs.remove(name);if(name.equals(customName))customName=null;}persistCustoms();persistActive();refreshCustomChips();applyStyle();}).show();return true;});}}
    private void createEditor(LinearLayout root){editor=new LinearLayout(this);editor.setOrientation(LinearLayout.VERTICAL);editor.setPadding(dp(10),dp(2),dp(10),dp(4));editor.setBackgroundColor(0xff191919);
        HorizontalScrollView scroll=new HorizontalScrollView(this);scroll.setHorizontalScrollBarEnabled(false);LinearLayout params=new LinearLayout(this);scroll.addView(params);
        for(int i=0;i<PARAM.length;i++){final int n=i;TextView t=button(PARAM[i],12);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,dp(34));lp.rightMargin=dp(4);params.addView(t,lp);t.setOnClickListener(v->{parameter=n;syncEditor();});}editor.addView(scroll,new LinearLayout.LayoutParams(-1,dp(38)));
        LinearLayout labels=new LinearLayout(this);labels.setGravity(Gravity.CENTER_VERTICAL);parameterLabel=new TextView(this);parameterLabel.setTextColor(FG);parameterLabel.setTextSize(13);labels.addView(parameterLabel,new LinearLayout.LayoutParams(0,dp(22),1));valueLabel=new TextView(this);valueLabel.setTextColor(ACCENT);labels.addView(valueLabel);editor.addView(labels);
        slider=new SeekBar(this);slider.setProgressTintList(android.content.res.ColorStateList.valueOf(ACCENT));slider.setThumbTintList(android.content.res.ColorStateList.valueOf(ACCENT));editor.addView(slider,new LinearLayout.LayoutParams(-1,dp(38)));slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onStartTrackingTouch(SeekBar b){}public void onStopTrackingTouch(SeekBar b){persistActive();}public void onProgressChanged(SeekBar b,int p,boolean user){if(syncing||!user)return;values[parameter]=bounded(parameter,p-(parameter>=8?0:100));showValue();applyStyle();}});
        LinearLayout buttons=new LinearLayout(this);String[] names={"Сброс","Сохранить +","Пресеты"};for(int i=0;i<names.length;i++){final int n=i;TextView t=button(names[i],12);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(34),1);lp.rightMargin=dp(4);buttons.addView(t,lp);t.setOnClickListener(v->{if(n==0){values=customName!=null&&customs.containsKey(customName)?customs.get(customName).clone():STYLES[style].clone();persistActive();syncEditor();applyStyle();}else if(n==1)saveCustom();else choosePreset();});}editor.addView(buttons);root.addView(editor);editor.setVisibility(View.GONE);syncEditor();}
    private void showValue(){if(parameterLabel==null)return;parameterLabel.setText(PARAM[parameter]+(parameter>=9?" · после съёмки":parameter==5||parameter==6||parameter==7?" · точный эффект на фото":""));valueLabel.setText((values[parameter]>0&&parameter<8?"+":"")+values[parameter]);}
    private void syncEditor(){if(slider==null)return;syncing=true;slider.setMax(parameter>=8?100:200);slider.setProgress(values[parameter]+(parameter>=8?0:100));showValue();syncing=false;}
    private void saveCustom(){EditText input=new EditText(this);input.setSingleLine(true);input.setText(customName==null?"Мой стиль "+(customs.size()+1):customName);new AlertDialog.Builder(this).setTitle("Сохранить фотостиль").setView(input).setNegativeButton("Отмена",null).setPositiveButton("Сохранить",(d,i)->{String name=input.getText().toString().trim();if(name.isEmpty())return;if(name.length()>32)name=name.substring(0,32);final String key=name;if(customs.containsKey(key)){new AlertDialog.Builder(this).setTitle("Заменить "+key+"?").setNegativeButton("Нет",null).setPositiveButton("Да",(dd,j)->storePreset(key)).show();}else if(customs.size()>=40)Toast.makeText(this,"Максимум 40 пресетов",Toast.LENGTH_SHORT).show();else storePreset(key);}).show();}
    private void storePreset(String name){customs.put(name,values.clone());customName=name;persistCustoms();persistActive();refreshCustomChips();applyStyle();}
    private void choosePreset(){ArrayList<String> names=new ArrayList<>(Arrays.asList(NAMES));names.addAll(customs.keySet());new AlertDialog.Builder(this).setTitle("Фотостили").setItems(names.toArray(new String[0]),(d,i)->{if(i<NAMES.length){style=i;customName=null;values=STYLES[i].clone();}else{customName=names.get(i);values=customs.get(customName).clone();}persistActive();syncEditor();applyStyle();}).show();}
    private static float[] matrix(int[] v,boolean approx){ColorMatrix m=new ColorMatrix();m.setSaturation(Math.max(0,1+v[2]/100f));float c=1+v[1]*.006f;float b=v[0]*.55f+128*(1-c);float warm=v[3]*.24f,tint=v[4]*.18f;float fade=1-v[8]*.0035f;float lift=v[8]*.30f;
        if(approx){b+=v[5]*.27f+v[7]*.12f+v[6]*.10f;c+= (v[6]-v[7])*.0015f;b-=128*(v[6]-v[7])*.0015f;}
        m.postConcat(new ColorMatrix(new float[]{c*fade,0,0,0,(b+warm+tint*.5f)*fade+lift,0,c*fade,0,0,(b-tint)*fade+lift,0,0,c*fade,0,(b-warm+tint*.5f)*fade+lift,0,0,0,1,0}));return m.getArray();}
    private void applyStyle(){Paint p=new Paint();p.setColorFilter(new ColorMatrixColorFilter(matrix(values,true)));texture.setLayerPaint(p);for(int i=0;i<chips.length;i++){boolean on=customName==null&&i==style;chips[i].setBackground(shape(on?ACCENT:0xff242424,18,0));chips[i].setTextColor(on?BG:FG);}for(TextView t:customChips){boolean on=t.getText().toString().equals(customName);t.setBackground(shape(on?ACCENT:0xff242424,18,0));t.setTextColor(on?BG:FG);}}
    private static boolean neutral(int[] v){for(int n:v)if(n!=0)return false;return true;}
    private static int luma(int p){return (((p>>16)&255)*77+((p>>8)&255)*150+(p&255)*29)>>8;}
    private static void process(Bitmap bmp,int[] v){int w=bmp.getWidth(),h=bmp.getHeight();float[] m=matrix(v,false);int[] curve=new int[256];for(int i=0;i<256;i++){float t=i/255f,mid=4*t*(1-t),shadow=(1-t)*(1-t)*t*6.75f,highlight=t*t*(1-t)*6.75f;curve[i]=clamp(i+v[5]*.45f*mid+v[7]*.60f*shadow+v[6]*.60f*highlight);}
        int[] prev=new int[w],row=new int[w],next=new int[w],out=new int[w];bmp.getPixels(row,0,w,0,0,w,1);System.arraycopy(row,0,prev,0,w);bmp.getPixels(next,0,w,0,Math.min(1,h-1),w,1);
        int rng=0x739af17;boolean detail=v[10]!=0||v[11]!=0;float den=v[10]/100f,sharp=v[11]/100f;
        for(int y=0;y<h;y++){float ny=2f*y/Math.max(1,h-1)-1;for(int x=0;x<w;x++){int p=row[x],r=(p>>16)&255,g=(p>>8)&255,b=p&255;
            if(detail){int a=row[Math.max(0,x-1)],c=row[Math.min(w-1,x+1)],u=prev[x],d=next[x];int lr=luma(p),avgL=(luma(a)+luma(c)+luma(u)+luma(d))/4;float weight=den*Math.max(0,1-Math.abs(lr-avgL)/32f)*.75f;int ar=(((a>>16)&255)+((c>>16)&255)+((u>>16)&255)+((d>>16)&255))/4,ag=(((a>>8)&255)+((c>>8)&255)+((u>>8)&255)+((d>>8)&255))/4,ab=((a&255)+(c&255)+(u&255)+(d&255))/4;float edge=sharp*.65f*(lr-avgL);r=clamp(r+(ar-r)*weight+edge);g=clamp(g+(ag-g)*weight+edge);b=clamp(b+(ab-b)*weight+edge);}
            int rr=curve[clamp(m[0]*r+m[1]*g+m[2]*b+m[4])],gg=curve[clamp(m[5]*r+m[6]*g+m[7]*b+m[9])],bb=curve[clamp(m[10]*r+m[11]*g+m[12]*b+m[14])];float dark=1;if(v[12]>0){float nx=2f*x/Math.max(1,w-1)-1;float radius=Math.max(0,(nx*nx+ny*ny)*.5f-.18f);dark=1-radius*v[12]*.008f;}
            int noise=0;if(v[9]>0){rng^=rng<<13;rng^=rng>>>17;rng^=rng<<5;noise=((rng&255)-128)*v[9]/500;}
            out[x]=0xff000000|(clamp(rr*dark+noise)<<16)|(clamp(gg*dark+noise)<<8)|clamp(bb*dark+noise);}
            bmp.setPixels(out,0,w,0,y,w,1);int[] swap=prev;prev=row;row=next;next=swap;if(y+2<h)bmp.getPixels(next,0,w,0,y+2,w,1);else System.arraycopy(row,0,next,0,w);}
    }
    private void capture(){if(camera==null||busy||!preview)return;busy=true;shutter.setAlpha(.45f);final int[] chosenStyle=values.clone();final String chosenName=customName==null?NAMES[style]:customName;status.setText("Съёмка…");try{Camera.CameraInfo info=new Camera.CameraInfo();Camera.getCameraInfo(cameraId,info);Camera.Parameters p=camera.getParameters();p.setRotation(info.facing==Camera.CameraInfo.CAMERA_FACING_FRONT?(info.orientation-deviceAngle+360)%360:(info.orientation+deviceAngle)%360);camera.setParameters(p);preview=false;camera.takePicture(null,null,(data,c)->{if(data==null||data.length==0){finishCapture("Ошибка: пустой JPEG");return;}if(camera==c&&resumed){try{c.startPreview();preview=true;}catch(Exception ignored){}}status.setText("Сохранение…");worker.execute(()->save(data,chosenStyle,chosenName));});}catch(Exception e){finishCapture("Не удалось снять фото");}}
    private void finishCapture(String message){if(isDestroyed())return;busy=false;shutter.setAlpha(1f);status.setText(message);if(resumed&&camera!=null&&!preview){try{camera.startPreview();preview=true;}catch(Exception e){closeCamera();startCamera();}}}
    private static int clamp(float v){return Math.max(0,Math.min(255,Math.round(v)));}
    private void save(byte[] data,int[] n,String nameStyle){File raw=null,tmp=null,out=null;Bitmap bmp=null;try{File dir=new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM),"NoteCamera");if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("DCIM");String name="NC_"+new SimpleDateFormat("yyyyMMdd_HHmmss_SSS",Locale.US).format(new Date())+".jpg";out=new File(dir,name);tmp=new File(dir,"."+name+".tmp");
        if(neutral(n)){try(FileOutputStream f=new FileOutputStream(tmp)){f.write(data);}}else{raw=File.createTempFile("raw_",".jpg",getCacheDir());try(FileOutputStream f=new FileOutputStream(raw)){f.write(data);}ExifInterface original=new ExifInterface(raw.getPath());BitmapFactory.Options opt=new BitmapFactory.Options();opt.inMutable=true;opt.inPreferredConfig=Bitmap.Config.ARGB_8888;bmp=BitmapFactory.decodeByteArray(data,0,data.length,opt);if(bmp==null)throw new IOException("JPEG decode");process(bmp,n);try(FileOutputStream f=new FileOutputStream(tmp)){if(!bmp.compress(Bitmap.CompressFormat.JPEG,95,f))throw new IOException("JPEG encode");}bmp.recycle();bmp=null;ExifInterface target=new ExifInterface(tmp.getPath());for(String tag:new String[]{ExifInterface.TAG_ORIENTATION,ExifInterface.TAG_DATETIME,ExifInterface.TAG_MAKE,ExifInterface.TAG_MODEL,ExifInterface.TAG_EXPOSURE_TIME,ExifInterface.TAG_FOCAL_LENGTH,ExifInterface.TAG_WHITE_BALANCE}){String value=original.getAttribute(tag);if(value!=null)target.setAttribute(tag,value);}target.saveAttributes();}
        if(!tmp.renameTo(out))throw new IOException("rename");final File done=out;MediaScannerConnection.scanFile(this,new String[]{done.getPath()},new String[]{"image/jpeg"},(path,uri)->ui.post(()->{if(uri!=null)lastUri=uri;}));ui.post(()->finishCapture("Сохранено · "+nameStyle));
        }catch(Exception|OutOfMemoryError e){if(out!=null&&out.exists())out.delete();ui.post(()->finishCapture("Не удалось сохранить фото"));}finally{if(bmp!=null)bmp.recycle();if(raw!=null)raw.delete();if(tmp!=null)tmp.delete();}}
    private void openGallery(){try{Intent i=lastUri!=null?new Intent(Intent.ACTION_VIEW).setDataAndType(lastUri,"image/jpeg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION):new Intent(Intent.ACTION_VIEW).setDataAndType(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,"image/*");startActivity(i);}catch(Exception e){Toast.makeText(this,"Галерея недоступна",Toast.LENGTH_SHORT).show();}}
}
