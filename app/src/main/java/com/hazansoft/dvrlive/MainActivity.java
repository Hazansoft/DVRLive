package com.hazansoft.dvrlive;

import android.Manifest;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.net.Uri;
import android.provider.Settings;
import android.provider.DocumentsContract;
import android.widget.*;
import androidx.activity.ComponentActivity;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;

public class MainActivity extends ComponentActivity {
    private PreviewView preview;
    private Switch microphone, lockMode;
    private Spinner duration;
    private Button start, stop, chooseFolder, usePhone, battery, reset, live;
    private TextView destination, batteryState;
    private String folderUri;
    private String folderLabel;
    private TextView status;
    private RecorderService service;
    private boolean bound, visible, pending;
    private long connectSince;
    private String uiError;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Runnable refresh=new Runnable(){
        public void run(){render();if(visible)handler.postDelayed(this,1000);}
    };
    private final ServiceConnection connection=new ServiceConnection(){
        @Override public void onServiceConnected(ComponentName name,IBinder binder){
            service=((RecorderService.LocalBinder)binder).service();
            connectSince=0;uiError=null;
            if(visible)service.attach(preview.getSurfaceProvider());
            render();
        }
        @Override public void onServiceDisconnected(ComponentName name){service=null;pending=false;connectSince=SystemClock.elapsedRealtime();render();}
        @Override public void onBindingDied(ComponentName name){service=null;pending=false;connectSince=0;render();}
        @Override public void onNullBinding(ComponentName name){service=null;pending=false;connectSince=0;render();}
    };
    private final androidx.activity.result.ActivityResultLauncher<String> cameraPermission=
        registerForActivityResult(new ActivityResultContracts.RequestPermission(),granted->{
            if(granted&&visible){uiError=null;connect();}
            else if(!granted){uiError="Autorisation caméra nécessaire.";render();}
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

    private final androidx.activity.result.ActivityResultLauncher<Intent> folderPicker=
        registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),result->{
            Intent data=result.getData();
            if(result.getResultCode()!=RESULT_OK||data==null||data.getData()==null)return;
            Uri uri=data.getData();
            try{
                if(!"com.android.externalstorage.documents".equals(uri.getAuthority()))
                    throw new IllegalArgumentException("Choisissez un dossier local.");
                int flags=data.getFlags()&(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                if((flags&Intent.FLAG_GRANT_WRITE_URI_PERMISSION)==0)throw new SecurityException();
                getContentResolver().takePersistableUriPermission(uri,flags);
                String id=DocumentsContract.getTreeDocumentId(uri);
                int colon=id.indexOf(':');
                String volume=colon<0?id:id.substring(0,colon);
                String relative=colon<0?"":id.substring(colon+1);
                folderUri=uri.toString();
                folderLabel=("primary".equalsIgnoreCase(volume)?"Téléphone":"Carte SD / volume externe")+" : "+relative;
                getSharedPreferences("dvr",MODE_PRIVATE).edit().putString("folder",folderUri).putString("folderLabel",folderLabel).apply();
                render();
            }catch(Exception e){Toast.makeText(this,"Dossier non accessible. Choisissez un dossier local autorisé.",Toast.LENGTH_LONG).show();}
        });
    private void selectFolder(){
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION|Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        try{folderPicker.launch(intent);}catch(Exception e){Toast.makeText(this,"Sélecteur de dossiers indisponible.",Toast.LENGTH_LONG).show();}
    }
    private void batterySettings(){
        try{startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));}
        catch(Exception e){startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())));}
    }

    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        LinearLayout root=new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad=(int)(16*getResources().getDisplayMetrics().density);
        root.setPadding(pad,pad,pad,pad);
        TextView title=new TextView(this);title.setText("DVR Live");title.setTextSize(26);root.addView(title);
        preview=new PreviewView(this);preview.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);root.addView(preview,new LinearLayout.LayoutParams(-1,0,1));
        microphone=new Switch(this);microphone.setText("Enregistrer le son");root.addView(microphone);
        lockMode=new Switch(this);lockMode.setText("Mode écran verrouillé (sans aperçu pendant la vidéo)");lockMode.setChecked(true);root.addView(lockMode);
        TextView label=new TextView(this);label.setText("Durée maximale");root.addView(label);
        duration=new Spinner(this);String[] hours=new String[23];
        for(int i=0;i<23;i++)hours[i]=(i+2)+" h";
        ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,hours);
        duration.setAdapter(adapter);root.addView(duration);
        start=new Button(this);start.setText("Démarrer");start.setEnabled(false);root.addView(start);
        stop=new Button(this);stop.setText("Arrêter");stop.setEnabled(false);root.addView(stop);
        status=new TextView(this);status.setText("Initialisation de la caméra…");root.addView(status);
        reset=new Button(this);reset.setText("Réinitialiser la caméra");root.addView(reset);
        reset.setOnClickListener(v->resetCamera());
        destination=new TextView(this);root.addView(destination);
        folderUri=getSharedPreferences("dvr",MODE_PRIVATE).getString("folder",null);
        folderLabel=getSharedPreferences("dvr",MODE_PRIVATE).getString("folderLabel","");
        LinearLayout storageRow=new LinearLayout(this);
        usePhone=new Button(this);usePhone.setText("Téléphone");storageRow.addView(usePhone,new LinearLayout.LayoutParams(0,-2,1));
        chooseFolder=new Button(this);chooseFolder.setText("Dossier / SD");storageRow.addView(chooseFolder,new LinearLayout.LayoutParams(0,-2,1));root.addView(storageRow);
        batteryState=new TextView(this);root.addView(batteryState);
        battery=new Button(this);battery.setText("Réglages batterie");root.addView(battery);
        usePhone.setOnClickListener(v->{folderUri=null;folderLabel="";getSharedPreferences("dvr",MODE_PRIVATE).edit().remove("folder").remove("folderLabel").apply();render();});
        chooseFolder.setOnClickListener(v->selectFolder());
        battery.setOnClickListener(v->batterySettings());
        Button diagnostic=new Button(this);diagnostic.setText("Diagnostic du blocage");root.addView(diagnostic);
        diagnostic.setOnClickListener(v->{
            String report=FreezeMonitor.read(this);
            new android.app.AlertDialog.Builder(this).setTitle("Diagnostic DVR Live").setMessage(report)
                .setPositiveButton("Copier",(d,w)->((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("DVR Live",report)))
                .setNegativeButton("Fermer",null).show();
        });
        live=new Button(this);live.setText("Diffusion Live (test)");live.setEnabled(false);root.addView(live);
        live.setOnClickListener(v->{
            if(!pending && service!=null && !service.busy()){
                startActivity(new Intent(this,LiveActivity.class));
            }
        });
        setContentView(root);
        FreezeMonitor.start(getApplicationContext());
        start.setOnClickListener(v->{
            if(service!=null&&service.canRetry()){service.retryCamera();render();return;}
            if(microphone.isChecked()&&ContextCompat.checkSelfPermission(this,Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)
                audioPermission.launch(Manifest.permission.RECORD_AUDIO);
            else checkNotification();
        });
        stop.setOnClickListener(v->{if(service!=null){service.requestStop();render();}});
        if(ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)
            cameraPermission.launch(Manifest.permission.CAMERA);
    }
    @Override protected void onStart(){
        super.onStart();visible=true;
        if(ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED)connect();
        handler.post(refresh);
    }
    private void connect(){
        if(!bound){
            connectSince=SystemClock.elapsedRealtime();
            try{bound=bindService(new Intent(this,RecorderService.class),connection,BIND_AUTO_CREATE);}
            catch(RuntimeException e){uiError="Connexion impossible : "+e.getClass().getSimpleName();bound=false;}
            if(!bound)connectSince=0;
        }
    }
    private void resetCamera(){
        if(pending || (service!=null&&service.busy()))return;
        uiError=null;
        if(ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED){
            cameraPermission.launch(Manifest.permission.CAMERA);return;
        }
        if(service!=null){service.resetCamera();render();return;}
        if(bound){try{unbindService(connection);}catch(IllegalArgumentException ignored){}bound=false;}
        connect();render();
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
                .putExtra("audio",microphone.isChecked()).putExtra("lockMode",lockMode.isChecked()).putExtra("hours",duration.getSelectedItemPosition()+2)
                .putExtra("folder",folderUri).putExtra("folderLabel",folderLabel);
            ContextCompat.startForegroundService(this,intent);
            handler.postDelayed(()->{pending=false;if(visible)render();},1500);
            render();
        }catch(Exception e){pending=false;status.setText("Impossible de démarrer : "+e.getClass().getSimpleName());}
    }
    private void render(){
        boolean busy=(service!=null&&service.busy())||pending;
        live.setEnabled(!busy && service!=null && service.ready());
        destination.setText("Stockage : "+(folderUri==null?"Téléphone / Films / DVRLive":folderLabel));
        usePhone.setEnabled(!busy);chooseFolder.setEnabled(!busy);battery.setEnabled(!busy);
        PowerManager pm=getSystemService(PowerManager.class);
        batteryState.setText(pm.isIgnoringBatteryOptimizations(getPackageName())?"Batterie : optimisation désactivée":"Batterie : optimisation active (peut interrompre la vidéo)");
        reset.setEnabled(!busy);lockMode.setEnabled(!busy);
        if(service==null){
            start.setEnabled(false);stop.setEnabled(false);microphone.setEnabled(!busy);duration.setEnabled(!busy);
            boolean waiting=connectSince!=0&&SystemClock.elapsedRealtime()-connectSince<10_000;
            status.setText(uiError!=null?uiError:ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED?"Autorisez la caméra puis appuyez sur Réinitialiser.":waiting?"Connexion à la caméra…":"Connexion indisponible. Appuyez sur Réinitialiser la caméra.");return;
        }
        boolean retry=service.canRetry();
        start.setText(retry?"Relancer la caméra":"Démarrer");
        start.setEnabled(!busy&&(service.ready()||retry));
        stop.setText(service.isStopping()?"Finalisation…":"Arrêter");
        stop.setEnabled(service.busy()&&!service.isStopping());
        microphone.setEnabled(!busy);duration.setEnabled(!busy);
        status.setText(service.status());
        preview.setVisibility(service.previewSuspended()?android.view.View.INVISIBLE:android.view.View.VISIBLE);
    }
    @Override protected void onStop(){
        visible=false;handler.removeCallbacks(refresh);
        if(service!=null)service.detach();
        if(bound){unbindService(connection);bound=false;}
        service=null;pending=false;connectSince=0;
        super.onStop();
    }
}
