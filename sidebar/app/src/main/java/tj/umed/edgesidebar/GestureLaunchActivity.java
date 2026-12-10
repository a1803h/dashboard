package tj.umed.edgesidebar;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Build;
import android.provider.Settings;

/** Selectable component for CustoMIUIzer. The LSPosed hook normally redirects it
 * before launch. If no compatible hook is installed, this is a no-display fallback. */
public final class GestureLaunchActivity extends Activity {
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        try{
            if(getSharedPreferences("sidebar",MODE_PRIVATE).getBoolean("enabled",false)
                && Settings.canDrawOverlays(this)){
                Intent intent=new Intent(this,SidebarService.class)
                    .setAction(SidebarService.ACTION_OPEN_PANEL);
                if(Build.VERSION.SDK_INT>=26)startForegroundService(intent);
                else startService(intent);
            }
        }catch(Exception ignored){}
        finally{
            finish();
            overridePendingTransition(0,0);
        }
    }
}
