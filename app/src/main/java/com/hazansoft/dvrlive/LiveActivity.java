package com.hazansoft.dvrlive;

import android.Manifest;
import android.app.Activity;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.text.InputType;
import android.view.Surface;
import android.view.WindowManager;
import android.widget.*;
import com.pedro.common.ConnectChecker;
import com.pedro.library.rtmp.RtmpCamera2;
import com.pedro.library.view.OpenGlView;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Foreground-only RTMP prototype; the existing DVR service is deliberately untouched. */
public class LiveActivity extends Activity {
    private EditText server, key;
    private Spinner quality, platform;
    private Switch microphone, save;
    private Button start, stop;
    private TextView status;
    private OpenGlView preview;
    private RtmpCamera2 camera;
    private boolean active, visible, surfaceReady, recordingStarted;
    private int session;
    private Uri recordingUri;
    private ParcelFileDescriptor recordingFd;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout root=new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad=(int)(12*getResources().getDisplayMetrics().density);
        root.setPadding(pad,pad,pad,pad);
        TextView title=new TextView(this);title.setText("DVR Live — Diffusion (test)");title.setTextSize(22);root.addView(title);
        preview=new OpenGlView(this);root.addView(preview,new LinearLayout.LayoutParams(-1,0,1));
        preview.getHolder().addCallback(new android.view.SurfaceHolder.Callback(){
            public void surfaceCreated(android.view.SurfaceHolder holder){surfaceReady=true;render();}
            public void surfaceChanged(android.view.SurfaceHolder holder,int format,int width,int height){}
            public void surfaceDestroyed(android.view.SurfaceHolder holder){surfaceReady=false;end("Aperçu fermé. Diffusion arrêtée.");}
        });
        platform=new Spinner(this);
        platform.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"Serveur RTMP / RTMPS","YouTube","Facebook","TikTok"}));root.addView(platform);
        server=new EditText(this);server.setSingleLine(true);server.setHint("Adresse du serveur RTMP(S)");server.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);server.setSaveEnabled(false);root.addView(server);
        key=new EditText(this);key.setSingleLine(true);key.setHint("Clé de diffusion (si séparée)");key.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);key.setSaveEnabled(false);root.addView(key);
        quality=new Spinner(this);quality.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"480p","720p","1080p"}));quality.setSelection(1);root.addView(quality);
        microphone=new Switch(this);microphone.setText("Activer le microphone");root.addView(microphone);
        save=new Switch(this);save.setText("Enregistrer aussi sur le téléphone");root.addView(save);
        start=new Button(this);start.setText("Démarrer le Live");root.addView(start);
        stop=new Button(this);stop.setText("Arrêter le Live");root.addView(stop);
        status=new TextView(this);status.setText("Test écran allumé. Utilisez une adresse et une clé fournies par votre plateforme.");root.addView(status);
        start.setOnClickListener(v->requestStart());
        stop.setOnClickListener(v->end("Diffusion arrêtée."));
        setContentView(root);render();
    }
    @Override protected void onStart(){super.onStart();visible=true;render();}
    private void render(){
        if(start==null)return;
        start.setEnabled(visible && surfaceReady && !active);
        stop.setEnabled(active);
        platform.setEnabled(!active);server.setEnabled(!active);key.setEnabled(!active);
        quality.setEnabled(!active);microphone.setEnabled(!active);save.setEnabled(!active);
    }
    private String endpoint(){
        String url=server.getText().toString().trim();
        String secret=key.getText().toString().trim();
        Uri parsed=Uri.parse(url);
        String scheme=parsed.getScheme();
        if(!("rtmp".equalsIgnoreCase(scheme)||"rtmps".equalsIgnoreCase(scheme)) || parsed.getHost()==null || url.matches(".*\\s.*")) return null;
        if(!secret.isEmpty()){
            if(secret.matches(".*\\s.*"))return null;
            url=(url.endsWith("/")?url:url+"/")+secret;
        }
        return url;
    }
    private void requestStart(){
        if(!visible||active||!surfaceReady)return;
        if(endpoint()==null){status.setText("Adresse RTMP / RTMPS invalide.");return;}
        java.util.ArrayList<String> permissions=new java.util.ArrayList<>();
        if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)permissions.add(Manifest.permission.CAMERA);
        if(microphone.isChecked()&&checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)permissions.add(Manifest.permission.RECORD_AUDIO);
        if(!permissions.isEmpty()){requestPermissions(permissions.toArray(new String[0]),3);return;}
        begin();
    }
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] results){
        super.onRequestPermissionsResult(code,permissions,results);
        if(code==3){status.setText("Vérifiez les autorisations, puis appuyez de nouveau sur Démarrer le Live.");}
    }
    private void begin(){
        String url=endpoint();if(url==null||active||!visible||!surfaceReady)return;
        final int token=++session;
        active=true;render();status.setText("Préparation du Live…");
        try{
            camera=new RtmpCamera2(preview,new ConnectChecker(){
                private void update(Runnable r){runOnUiThread(()->{if(active&&token==session)r.run();});}
                public void onConnectionStarted(String ignored){update(()->status.setText("Connexion au serveur…"));}
                public void onConnectionSuccess(){update(()->status.setText("LIVE connecté"+(recordingStarted?" — enregistrement local":"")));}
                public void onConnectionFailed(String reason){update(()->{
                    try{
                        if(camera!=null&&camera.getStreamClient().reTry(4000,reason,null)){
                            status.setText("Connexion perdue — reconnexion…");return;
                        }
                    }catch(RuntimeException ignored){}
                    networkEnded("Connexion impossible ou interrompue.");
                });}
                public void onDisconnect(){update(()->{if(camera!=null&&!camera.isStreaming())networkEnded("Serveur déconnecté.");});}
                public void onAuthError(){update(()->networkEnded("Authentification refusée. Vérifiez la clé de diffusion."));}
                public void onAuthSuccess(){}
                public void onNewBitrate(long bitrate){}
            });
            camera.getStreamClient().setLogs(false);
            camera.getStreamClient().setReTries(5);
            int q=quality.getSelectedItemPosition();
            int width=q==0?640:q==1?1280:1920, height=q==0?480:q==1?720:1080;
            int bitrate=q==0?1200000:q==1?2500000:4500000;
            if(!camera.prepareVideo(width,height,30,bitrate,90))throw new IllegalStateException("Vidéo");
            boolean withAudio=microphone.isChecked();
            if(withAudio&&!camera.prepareAudio(128000,44100,true))throw new IllegalStateException("Audio");
            camera.getStreamClient().setOnlyVideo(!withAudio);
            if(save.isChecked()){
                ContentValues values=new ContentValues();
                values.put(MediaStore.Video.Media.DISPLAY_NAME,"LIVE_"+new SimpleDateFormat("yyyyMMdd_HHmmss_SSS",Locale.US).format(new Date())+".mp4");
                values.put(MediaStore.Video.Media.MIME_TYPE,"video/mp4");
                values.put(MediaStore.Video.Media.RELATIVE_PATH,Environment.DIRECTORY_MOVIES+"/DVRLive");
                values.put(MediaStore.Video.Media.IS_PENDING,1);
                recordingUri=getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,values);
                if(recordingUri==null)throw new java.io.IOException("Stockage");
                recordingFd=getContentResolver().openFileDescriptor(recordingUri,"rw");
                if(recordingFd==null)throw new java.io.IOException("Stockage");
            }
            camera.startStream(url);
            if(recordingFd!=null){camera.startRecord(recordingFd.getFileDescriptor());recordingStarted=true;}
        }catch(Exception e){end("Démarrage impossible. Vérifiez les permissions, la caméra et la résolution.");}
    }
    private void networkEnded(String message){
        if(recordingStarted&&camera!=null){
            try{if(camera.isStreaming())camera.stopStream();status.setText(message+" Enregistrement local maintenu. Appuyez sur Arrêter.");return;}
            catch(RuntimeException ignored){}
        }
        end(message);
    }
    private void end(String message){
        if(!active)return;
        active=false;session++;
        boolean saved=false;
        RtmpCamera2 old=camera;camera=null;
        if(old!=null){
            try{if(recordingFd!=null){old.stopRecord();saved=recordingStarted;}}catch(RuntimeException ignored){}
            try{if(old.isStreaming())old.stopStream();}catch(RuntimeException ignored){}
            try{old.stopPreview();}catch(RuntimeException ignored){}
        }
        if(recordingFd!=null){try{saved=saved&&recordingFd.getStatSize()>0;recordingFd.close();}catch(Exception ignored){saved=false;}recordingFd=null;}
        if(recordingUri!=null){
            try{
                if(saved){ContentValues v=new ContentValues();v.put(MediaStore.Video.Media.IS_PENDING,0);getContentResolver().update(recordingUri,v,null,null);}
                else getContentResolver().delete(recordingUri,null,null);
            }catch(Exception ignored){saved=false;}
            recordingUri=null;
        }
        boolean attempted=recordingStarted;recordingStarted=false;
        status.setText(message+(saved?" Vidéo : Films/DVRLive.":attempted?" Vidéo non confirmée.":""));
        render();
    }
    @Override protected void onStop(){visible=false;end("Application en arrière-plan : Live arrêté.");render();super.onStop();}
}
