package com.hazansoft.dvrlive;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;
import android.provider.MediaStore;
import android.provider.DocumentsContract;
import android.net.Uri;
import androidx.camera.core.*;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.video.*;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.LifecycleService;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.TimeUnit;

public class RecorderService extends LifecycleService {
    public static final String START="com.hazansoft.dvrlive.START", STOP="com.hazansoft.dvrlive.STOP";
    private static final String CHANNEL="recording";
    private static final int NOTIFICATION=42;
    private final IBinder binder=new LocalBinder();
    public class LocalBinder extends Binder { public RecorderService service(){return RecorderService.this;} }
    private ProcessCameraProvider provider;
    private Preview preview;
    private Preview.SurfaceProvider surface;
    private VideoCapture<Recorder> capture;
    private Recording recording;
    private boolean loading, active, stopping, destroyed;
    private final Handler mainHandler=new Handler(Looper.getMainLooper());
    private long sessionId, cameraAttempt;
    private Runnable cameraTimeout;
    private String recoveryNotice;
    private final Runnable stopTimeout=()->{
        if(active && stopping && !destroyed) recoverCamera("Finalisation trop longue. La dernière vidéo peut être incomplète.");
    };
    private boolean audio, lockMode, previewSuspended;
    private CameraSelector selector;
    public boolean previewSuspended(){return previewSuspended;}
    private void suspendPreview(){
        if(previewSuspended||provider==null||preview==null)return;
        provider.unbind(preview);
        previewSuspended=true;
    }
    private void restorePreview(){
        if(!previewSuspended)return;
        previewSuspended=false;
        if(provider==null||capture==null||selector==null||surface==null)return;
        try{preview=new Preview.Builder().build();preview.setSurfaceProvider(surface);provider.bindToLifecycle(this,selector,preview);}
        catch(RuntimeException e){unbindCamera();initCamera();}
    }
    private int hours;
    private String folderUri, folderLabel;
    private PowerManager.WakeLock wake;
    private String status="Initialisation de la caméra…";

    @Override public IBinder onBind(Intent intent){super.onBind(intent); return binder;}
    public boolean busy(){return active;}
    public boolean ready(){return capture!=null && !active;}
    public boolean isStopping(){return stopping;}
    public boolean canRetry(){return !active && !loading && !destroyed && capture==null;}
    public void retryCamera(){if(canRetry())resetCamera();}
    public void resetCamera(){
        if(active||destroyed)return;
        clearCameraTimeout();cameraAttempt++;loading=false;
        unbindCamera();status="Relance de la caméra…";initCamera();
    }
    private void clearCameraTimeout(){if(cameraTimeout!=null){mainHandler.removeCallbacks(cameraTimeout);cameraTimeout=null;}}
    private void unbindCamera(){
        try{if(provider!=null){if(preview!=null)provider.unbind(preview);if(capture!=null)provider.unbind(capture);}}
        catch(RuntimeException ignored){}
        preview=null;capture=null;previewSuspended=false;
    }
    public String status(){return status;}
    public void attach(Preview.SurfaceProvider s){
        surface=s;
        if(previewSuspended && !active){restorePreview();}
        else if(!previewSuspended && preview!=null){
            preview.setSurfaceProvider(s);
            if(provider!=null&&selector!=null&&!provider.isBound(preview)){try{provider.bindToLifecycle(this,selector,preview);}catch(RuntimeException e){status="Aperçu indisponible : "+e.getClass().getSimpleName();}}
        }
        initCamera();
    }
    public void detach(){
        surface=null;
        if(preview!=null&&!previewSuspended) preview.setSurfaceProvider(null);
    }
    private void initCamera(){
        if(capture!=null || loading || destroyed) return;
        loading=true;
        final long attempt=++cameraAttempt;
        cameraTimeout=()->{
            if(destroyed||attempt!=cameraAttempt||!loading)return;
            cameraAttempt++;loading=false;cameraTimeout=null;
            unbindCamera();status="Caméra sans réponse. Appuyez sur Réinitialiser la caméra.";
            if(active)finishSession(status);
        };
        mainHandler.postDelayed(cameraTimeout,10_000);
        var future=ProcessCameraProvider.getInstance(this);
        future.addListener(()->{
            if(destroyed||attempt!=cameraAttempt) return;
            clearCameraTimeout();loading=false;
            try{
                provider=future.get();
                preview=new Preview.Builder().build();
                preview.setSurfaceProvider(surface);
                Recorder recorder=new Recorder.Builder().setQualitySelector(QualitySelector.from(Quality.HD)).build();
                capture=VideoCapture.withOutput(recorder);
                selector=provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)?CameraSelector.DEFAULT_BACK_CAMERA:CameraSelector.DEFAULT_FRONT_CAMERA;
                Camera camera=provider.bindToLifecycle(this,selector,preview,capture);
                camera.getCameraInfo().getCameraState().observe(this,state->{
                    if(destroyed||attempt!=cameraAttempt||active)return;
                    if(state.getError()!=null){status="Caméra : erreur "+state.getError().getCode()+". Réinitialisez la caméra si l’image reste noire.";}
                });
                if(active) begin(); else {
                    status=recoveryNotice==null?"Caméra prête.":recoveryNotice+" Caméra prête.";
                    recoveryNotice=null;
                }
            }catch(Exception e){
                unbindCamera(); status="Caméra indisponible : "+e.getClass().getSimpleName();
                if(active) finishSession(status);
            }
        },ContextCompat.getMainExecutor(this));
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        super.onStartCommand(intent,flags,startId);
        if(intent==null){stopSelf();return START_NOT_STICKY;}
        if(STOP.equals(intent.getAction())){
            requestStop(); return START_NOT_STICKY;
        }
        if(!START.equals(intent.getAction()) || active) return START_NOT_STICKY;
        audio=intent.getBooleanExtra("audio",false);
        lockMode=intent.getBooleanExtra("lockMode",true);
        folderUri=intent.getStringExtra("folder");
        folderLabel=intent.getStringExtra("folderLabel");
        hours=Math.max(2,Math.min(24,intent.getIntExtra("hours",2)));
        active=true; stopping=false; sessionId++; status="Démarrage de l’enregistrement…";
        try{
            NotificationManager manager=getSystemService(NotificationManager.class);
            manager.createNotificationChannel(new NotificationChannel(CHANNEL,"Enregistrement DVR Live",NotificationManager.IMPORTANCE_LOW));
            Notification n=notification();
            if(Build.VERSION.SDK_INT>=30){
                int type=ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA;
                if(audio) type|=ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
                startForeground(NOTIFICATION,n,type);
            }else startForeground(NOTIFICATION,n);
            PowerManager pm=getSystemService(PowerManager.class);
            wake=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"DVRLive:Recording");
            wake.acquire(TimeUnit.HOURS.toMillis(hours)+TimeUnit.MINUTES.toMillis(5));
            if(capture!=null) begin(); else initCamera();
        }catch(Exception e){finishSession("Démarrage impossible : "+e.getClass().getSimpleName());}
        return START_NOT_STICKY;
    }
    private Notification notification(){
        int flags=PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open=PendingIntent.getActivity(this,1,new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),flags);
        PendingIntent stop=PendingIntent.getService(this,2,new Intent(this,RecorderService.class).setAction(STOP),flags);
        Notification.Builder b=new Notification.Builder(this,CHANNEL)
          .setSmallIcon(android.R.drawable.presence_video_online).setContentTitle("DVR Live — caméra active")
          .setContentText(audio?"Enregistrement vidéo et audio":"Enregistrement vidéo sans audio")
          .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
          .addAction(android.R.drawable.ic_media_pause,"Arrêter",stop);
        if(Build.VERSION.SDK_INT>=31)b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return b.build();
    }
    private void begin(){
        if(!active || stopping || recording!=null) return;
        FreezeMonitor.phase="Préparation vidéo";
        ParcelFileDescriptor fd=null;
        Uri created=null;
        try{
            if(lockMode)suspendPreview();
            String filename="DVR_"+new SimpleDateFormat("yyyyMMdd_HHmmss_SSS",Locale.US).format(new Date())+".mp4";
            ContentValues values=new ContentValues();
            values.put(MediaStore.Video.Media.DISPLAY_NAME,filename);
            values.put(MediaStore.Video.Media.MIME_TYPE,"video/mp4");
            values.put(MediaStore.Video.Media.RELATIVE_PATH,Environment.DIRECTORY_MOVIES+"/DVRLive");
            long limit=TimeUnit.HOURS.toMillis(hours);
            PendingRecording pending;
            if(folderUri==null){
                MediaStoreOutputOptions options=new MediaStoreOutputOptions.Builder(getContentResolver(),MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
                    .setContentValues(values).setDurationLimitMillis(limit).build();
                pending=capture.getOutput().prepareRecording(this,options);
            }else{
                Uri tree=Uri.parse(folderUri);
                if(!"com.android.externalstorage.documents".equals(tree.getAuthority()))throw new SecurityException();
                Uri parent=DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));
                created=DocumentsContract.createDocument(getContentResolver(),parent,"video/mp4",filename);
                if(created==null)throw new java.io.IOException("Dossier inaccessible");
                fd=getContentResolver().openFileDescriptor(created,"rw");
                if(fd==null)throw new java.io.IOException("Fichier inaccessible");
                FileDescriptorOutputOptions options=new FileDescriptorOutputOptions.Builder(fd).setDurationLimitMillis(limit).build();
                pending=capture.getOutput().prepareRecording(this,options);
            }
            if(audio) pending=pending.withAudioEnabled();
            final long currentSession=sessionId;
            recording=pending.start(ContextCompat.getMainExecutor(this),event->{
                if(destroyed || currentSession!=sessionId) return;
                if(event instanceof VideoRecordEvent.Start){FreezeMonitor.phase="Enregistrement actif";if(!stopping) status="Enregistrement en cours…";}
                else if(event instanceof VideoRecordEvent.Status && !stopping){
                    long s=TimeUnit.NANOSECONDS.toSeconds(event.getRecordingStats().getRecordedDurationNanos());
                    status=String.format(Locale.US,"Enregistrement : %02d:%02d:%02d",s/3600,(s/60)%60,s%60);
                }else if(event instanceof VideoRecordEvent.Finalize){
                    VideoRecordEvent.Finalize f=(VideoRecordEvent.Finalize)event;
                    recording=null;
                    finishSession(!f.hasError()||f.getError()==VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED
                      ?"Vidéo enregistrée : "+(folderUri==null?"Films/DVRLive":folderLabel):"Enregistrement interrompu (code "+f.getError()+"). Vérifiez le dossier choisi.");
                }
            });
        }catch(Exception e){
            if(created!=null){try{DocumentsContract.deleteDocument(getContentResolver(),created);}catch(Exception ignored){}}
            finishSession(folderUri==null?"Enregistrement impossible : "+e.getClass().getSimpleName():"Impossible d’écrire dans le dossier choisi. Vérifiez la carte SD et les autorisations.");
        }finally{if(fd!=null){try{fd.close();}catch(java.io.IOException ignored){}}}
    }
    public void requestStop(){
        if(!active){stopSelf();return;}
        if(stopping) return;
        stopping=true;FreezeMonitor.phase="Finalisation";status="Finalisation de la vidéo…";
        if(recording==null){finishSession("Enregistrement annulé.");return;}
        mainHandler.removeCallbacks(stopTimeout);
        mainHandler.postDelayed(stopTimeout,20_000);
        try{recording.stop();}
        catch(RuntimeException e){recoverCamera("Arrêt interrompu. La dernière vidéo peut être incomplète.");}
    }
    private void recoverCamera(String message){
        mainHandler.removeCallbacks(stopTimeout);
        sessionId++; // Ignore callbacks from the abandoned session.
        Recording old=recording; recording=null;
        if(old!=null){try{old.close();}catch(RuntimeException ignored){}}
        try{
            if(provider!=null){
                if(preview!=null)provider.unbind(preview);
                if(capture!=null)provider.unbind(capture);
            }
        }catch(RuntimeException ignored){}
        capture=null;preview=null;previewSuspended=false;
        recoveryNotice=message;
        finishSession(message);
        if(surface!=null && !destroyed)initCamera();
    }
    private void releaseWake(){if(wake!=null){if(wake.isHeld())wake.release();wake=null;}}
    private void finishSession(String message){
        mainHandler.removeCallbacks(stopTimeout);
        active=false;stopping=false;status=message;FreezeMonitor.phase="Repos";
        restorePreview();
        releaseWake();stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();
    }
    @Override public void onDestroy(){
        destroyed=true;
        cameraAttempt++;clearCameraTimeout();
        mainHandler.removeCallbacks(stopTimeout);
        if(recording!=null){try{recording.close();}catch(RuntimeException ignored){}recording=null;}
        releaseWake();
        if(provider!=null){if(preview!=null)provider.unbind(preview);if(capture!=null)provider.unbind(capture);}
        super.onDestroy();
    }
}
