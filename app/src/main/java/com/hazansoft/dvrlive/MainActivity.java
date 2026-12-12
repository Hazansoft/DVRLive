package com.hazansoft.dvrlive;

import android.Manifest;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.widget.*;
import androidx.activity.ComponentActivity;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;

public class MainActivity extends ComponentActivity {
    private PreviewView preview;
    private Switch microphone;
    private Spinner duration;
    private Button start, stop;
    private TextView status;
    private RecorderService service;
    private boolean bound, visible, pending;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Runnable refresh=new Runnable(){
        public void run(){render();if(visible)handler.postDelayed(this,400);}
    };
    private final ServiceConnection connection=new ServiceConnection(){
        @Override public void onServiceConnected(ComponentName name,IBinder binder){
            service=((RecorderService.LocalBinder)binder).service();
            if(visible)service.attach(preview.getSurfaceProvider());
            render();
        }
        @Override public void onServiceDisconnected(ComponentName name){service=null;pending=false;render();}
    };
    private final androidx.activity.result.ActivityResultLauncher<String> cameraPermission=
        registerForActivityResult(new ActivityResultContracts.RequestPermission(),granted->{
            if(granted&&visible)connect();
            else if(!granted)status.setText("Autorisation caméra nécessaire.");
        });
    private final androidx.activity.result.ActivityResultLauncher<String> audioPermission=
        registerForActivityResult(new ActivityResultContracts.RequestPermission(),granted->{
            if(granted&&visible)checkNotification();
            else status.setText("Micro refusé. Désactivez le micro ou autorisez-le.");
        });
    private final androidx.activity.result.ActivityResultLauncher<String> notificationPermission=
        registerForActivityResult(new ActivityResultContracts.RequestPermission(),granted->{
            if(granted&&visible)begin();
            else status.setText("Autorisez les notifications pour afficher l’enregistrement actif.");
        });

    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        LinearLayout root=new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad=(int)(16*getResources().getDisplayMetrics().density);
        root.setPadding(pad,pad,pad,pad);
        TextView title=new TextView(this);title.setText("DVR Live");title.setTextSize(26);root.addView(title);
        preview=new PreviewView(this);root.addView(preview,new LinearLayout.LayoutParams(-1,0,1));
        microphone=new Switch(this);microphone.setText("Enregistrer le son");root.addView(microphone);
        TextView label=new TextView(this);label.setText("Durée maximale");root.addView(label);
        duration=new Spinner(this);String[] hours=new String[23];
        for(int i=0;i<23;i++)hours[i]=(i+2)+" h";
        ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,hours);
        duration.setAdapter(adapter);root.addView(duration);
        start=new Button(this);start.setText("Démarrer");start.setEnabled(false);root.addView(start);
        stop=new Button(this);stop.setText("Arrêter");stop.setEnabled(false);root.addView(stop);
        status=new TextView(this);status.setText("Initialisation de la caméra…");root.addView(status);
        setContentView(root);
        start.setOnClickListener(v->{
            if(microphone.isChecked()&&ContextCompat.checkSelfPermission(this,Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)
                audioPermission.launch(Manifest.permission.RECORD_AUDIO);
            else checkNotification();
        });
        stop.setOnClickListener(v->{if(service!=null)service.requestStop();});
        if(ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)
            cameraPermission.launch(Manifest.permission.CAMERA);
    }
    @Override protected void onStart(){
        super.onStart();visible=true;
        if(ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED)connect();
        handler.post(refresh);
    }
    private void connect(){
        if(!bound)bound=bindService(new Intent(this,RecorderService.class),connection,BIND_AUTO_CREATE);
    }
    private void checkNotification(){
        if(Build.VERSION.SDK_INT>=33&&ContextCompat.checkSelfPermission(this,Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS);
        else begin();
    }
    private void begin(){
        if(!visible||service==null||!service.ready()||pending)return;
        try{
            pending=true;
            Intent intent=new Intent(this,RecorderService.class).setAction(RecorderService.START)
                .putExtra("audio",microphone.isChecked()).putExtra("hours",duration.getSelectedItemPosition()+2);
            ContextCompat.startForegroundService(this,intent);
            handler.postDelayed(()->{pending=false;if(visible)render();},1500);
            render();
        }catch(Exception e){pending=false;status.setText("Impossible de démarrer : "+e.getClass().getSimpleName());}
    }
    private void render(){
        if(service==null){start.setEnabled(false);stop.setEnabled(false);return;}
        boolean busy=service.busy()||pending;
        start.setEnabled(!busy&&service.ready());stop.setEnabled(service.busy());
        microphone.setEnabled(!busy);duration.setEnabled(!busy);
        status.setText(service.status());
    }
    @Override protected void onStop(){
        visible=false;handler.removeCallbacks(refresh);
        if(service!=null)service.detach();
        if(bound){unbindService(connection);bound=false;}
        service=null;pending=false;
        super.onStop();
    }
}
