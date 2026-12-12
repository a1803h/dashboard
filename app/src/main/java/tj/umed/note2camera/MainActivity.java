package tj.umed.note2camera;
import android.Manifest;
import android.app.Activity;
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
    private static final String[] NAMES={"Оригинал","Мягкий","Тёплый","Холодный","Яркий","Плёнка","Ч/Б"};
    private static final float[][] STYLES={{1,1,1,1,1,0,0},{.82f,.91f,1,1,1,4,0},{1.03f,1.02f,1.045f,1,.94f,0,4},{.92f,1.03f,.96f,1,1.05f,0,-4},{1.20f,1.07f,1,1,1,0,0},{.76f,1.08f,1.035f,1,.95f,4,3},{0,1.10f,1,1,1,0,0}};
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
        for(int i=0;i<Camera.getNumberOfCameras();i++){Camera.CameraInfo inf=new Camera.CameraInfo(); Camera.getCameraInfo(i,inf); if(inf.facing==Camera.CameraInfo.CAMERA_FACING_BACK){cameraId=i;break;}}
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(BG);setContentView(root);
        LinearLayout top=new LinearLayout(this);top.setGravity(Gravity.CENTER_VERTICAL);top.setPadding(dp(12),dp(6),dp(12),dp(6));
        TextView title=new TextView(this);title.setText("NOTE CAMERA");title.setTextColor(FG);title.setTextSize(15);title.setTypeface(null,Typeface.BOLD);title.setGravity(Gravity.CENTER_VERTICAL);top.addView(title,new LinearLayout.LayoutParams(0,dp(44),1));
        flash=button("Всп. выкл",12);top.addView(flash,new LinearLayout.LayoutParams(dp(105),dp(40)));flash.setOnClickListener(v->cycleFlash());root.addView(top);
        viewfinder=new FrameLayout(this);viewfinder.setBackgroundColor(Color.BLACK);root.addView(viewfinder,new LinearLayout.LayoutParams(-1,0,1));
        texture=new TextureView(this);texture.setSurfaceTextureListener(this);viewfinder.addView(texture,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));viewfinder.addOnLayoutChangeListener((v,l,t,r,bt,ol,ot,or,ob)->fitPreview());texture.setOnTouchListener((v,e)->{if(e.getAction()==MotionEvent.ACTION_UP){focus(e.getX(),e.getY());return true;}return true;});
        focusMark=new TextView(this);focusMark.setBackground(shape(Color.TRANSPARENT,6,ACCENT));focusMark.setVisibility(View.INVISIBLE);viewfinder.addView(focusMark,new FrameLayout.LayoutParams(dp(54),dp(54)));
        status=new TextView(this);status.setGravity(Gravity.CENTER);status.setTextColor(0xffaaaaaa);status.setTextSize(12);status.setText("Запуск камеры");root.addView(status,new LinearLayout.LayoutParams(-1,dp(32)));
        HorizontalScrollView scroll=new HorizontalScrollView(this);scroll.setHorizontalScrollBarEnabled(false);LinearLayout strip=new LinearLayout(this);strip.setPadding(dp(12),0,dp(12),0);scroll.addView(strip);chips=new TextView[NAMES.length];
        for(int i=0;i<NAMES.length;i++){final int n=i;TextView chip=button(NAMES[i],13);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,dp(42));lp.rightMargin=dp(6);strip.addView(chip,lp);chips[i]=chip;chip.setOnClickListener(v->{style=n;getPreferences(0).edit().putInt("style",n).apply();applyStyle();});}root.addView(scroll,new LinearLayout.LayoutParams(-1,dp(50)));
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
    private static float[] matrix(int n){float[] s=STYLES[n];ColorMatrix m=new ColorMatrix();m.setSaturation(s[0]);float c=s[1];float t=128*(1-c)+s[5];m.postConcat(new ColorMatrix(new float[]{c*s[2],0,0,0,t+s[6],0,c*s[3],0,0,t,0,0,c*s[4],0,t-s[6],0,0,0,1,0}));return m.getArray();}
    private void applyStyle(){Paint p=new Paint();if(style!=0)p.setColorFilter(new ColorMatrixColorFilter(matrix(style)));texture.setLayerPaint(p);for(int i=0;i<chips.length;i++){chips[i].setBackground(shape(i==style?ACCENT:0xff242424,18,0));chips[i].setTextColor(i==style?BG:FG);}}
    private void capture(){if(camera==null||busy||!preview)return;busy=true;shutter.setAlpha(.45f);final int chosenStyle=style;status.setText("Съёмка…");try{Camera.CameraInfo info=new Camera.CameraInfo();Camera.getCameraInfo(cameraId,info);Camera.Parameters p=camera.getParameters();p.setRotation(info.facing==Camera.CameraInfo.CAMERA_FACING_FRONT?(info.orientation-deviceAngle+360)%360:(info.orientation+deviceAngle)%360);camera.setParameters(p);preview=false;camera.takePicture(null,null,(data,c)->{if(data==null||data.length==0){finishCapture("Ошибка: пустой JPEG");return;}if(camera==c&&resumed){try{c.startPreview();preview=true;}catch(Exception ignored){}}status.setText("Сохранение…");worker.execute(()->save(data,chosenStyle));});}catch(Exception e){finishCapture("Не удалось снять фото");}}
    private void finishCapture(String message){if(isDestroyed())return;busy=false;shutter.setAlpha(1f);status.setText(message);if(resumed&&camera!=null&&!preview){try{camera.startPreview();preview=true;}catch(Exception e){closeCamera();startCamera();}}}
    private static int clamp(float v){return Math.max(0,Math.min(255,Math.round(v)));}
    private void save(byte[] data,int n){File raw=null,tmp=null,out=null;Bitmap bmp=null;try{File dir=new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM),"NoteCamera");if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("DCIM");String name="NC_"+new SimpleDateFormat("yyyyMMdd_HHmmss_SSS",Locale.US).format(new Date())+".jpg";out=new File(dir,name);tmp=new File(dir,"."+name+".tmp");
        if(n==0){try(FileOutputStream f=new FileOutputStream(tmp)){f.write(data);}}else{raw=File.createTempFile("raw_",".jpg",getCacheDir());try(FileOutputStream f=new FileOutputStream(raw)){f.write(data);}ExifInterface original=new ExifInterface(raw.getPath());BitmapFactory.Options opt=new BitmapFactory.Options();opt.inMutable=true;opt.inPreferredConfig=Bitmap.Config.ARGB_8888;bmp=BitmapFactory.decodeByteArray(data,0,data.length,opt);if(bmp==null)throw new IOException("JPEG decode");float[] m=matrix(n);int w=bmp.getWidth(),h=bmp.getHeight();int[] row=new int[w];for(int y=0;y<h;y++){bmp.getPixels(row,0,w,0,y,w,1);for(int x=0;x<w;x++){int px=row[x],r=(px>>16)&255,g=(px>>8)&255,b=px&255;row[x]=0xff000000|(clamp(m[0]*r+m[1]*g+m[2]*b+m[4])<<16)|(clamp(m[5]*r+m[6]*g+m[7]*b+m[9])<<8)|clamp(m[10]*r+m[11]*g+m[12]*b+m[14]);}bmp.setPixels(row,0,w,0,y,w,1);}try(FileOutputStream f=new FileOutputStream(tmp)){if(!bmp.compress(Bitmap.CompressFormat.JPEG,95,f))throw new IOException("JPEG encode");}bmp.recycle();bmp=null;ExifInterface target=new ExifInterface(tmp.getPath());for(String tag:new String[]{ExifInterface.TAG_ORIENTATION,ExifInterface.TAG_DATETIME,ExifInterface.TAG_MAKE,ExifInterface.TAG_MODEL,ExifInterface.TAG_EXPOSURE_TIME,ExifInterface.TAG_FOCAL_LENGTH,ExifInterface.TAG_WHITE_BALANCE}){String value=original.getAttribute(tag);if(value!=null)target.setAttribute(tag,value);}target.saveAttributes();}
        if(!tmp.renameTo(out))throw new IOException("rename");final File done=out;MediaScannerConnection.scanFile(this,new String[]{done.getPath()},new String[]{"image/jpeg"},(path,uri)->ui.post(()->{if(uri!=null)lastUri=uri;}));ui.post(()->finishCapture("Сохранено · "+NAMES[n]));
        }catch(Exception|OutOfMemoryError e){if(out!=null&&out.exists())out.delete();ui.post(()->finishCapture("Не удалось сохранить фото"));}finally{if(bmp!=null)bmp.recycle();if(raw!=null)raw.delete();if(tmp!=null)tmp.delete();}}
    private void openGallery(){try{Intent i=lastUri!=null?new Intent(Intent.ACTION_VIEW).setDataAndType(lastUri,"image/jpeg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION):new Intent(Intent.ACTION_VIEW).setDataAndType(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,"image/*");startActivity(i);}catch(Exception e){Toast.makeText(this,"Галерея недоступна",Toast.LENGTH_SHORT).show();}}
}
