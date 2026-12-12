package com.hazansoft.dvrlive;

import android.Manifest;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.WindowManager;
import android.widget.*;
import androidx.activity.ComponentActivity;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.video.*;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

public class MainActivity extends ComponentActivity {
    private PreviewView preview;
    private Switch microphone;
    private Spinner duration;
    private Button start, stop;
    private TextView status;
    private VideoCapture<Recorder> capture;
    private Recording recording;
    private boolean starting;
    private final androidx.activity.result.ActivityResultLauncher<String> cameraPermission =
        registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
            if (granted) bindCamera(); else status.setText("Autorisation caméra nécessaire.");
        });
    private final androidx.activity.result.ActivityResultLauncher<String> audioPermission =
        registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
            if (granted && !isFinishing() && getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) beginRecording();
            else status.setText("Micro refusé ou application inactive. Réessayez ou désactivez le micro.");
        });

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int)(16 * getResources().getDisplayMetrics().density);
        root.setPadding(pad,pad,pad,pad);
        TextView title = new TextView(this); title.setText("DVR Live"); title.setTextSize(26);
        root.addView(title);
        preview = new PreviewView(this);
        root.addView(preview,new LinearLayout.LayoutParams(-1,0,1));
        microphone = new Switch(this); microphone.setText("Enregistrer le son"); root.addView(microphone);
        TextView label = new TextView(this); label.setText("Durée maximale (prototype au premier plan)"); root.addView(label);
        duration = new Spinner(this);
        String[] hours = new String[23];
        for(int i=0;i<23;i++) hours[i]=(i+2)+" h";
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,hours);
        duration.setAdapter(adapter); root.addView(duration);
        start = new Button(this); start.setText("Démarrer"); start.setEnabled(false); root.addView(start);
        stop = new Button(this); stop.setText("Arrêter"); stop.setEnabled(false); root.addView(stop);
        status = new TextView(this); status.setText("Initialisation de la caméra…"); root.addView(status);
        setContentView(root);
        start.setOnClickListener(v -> {
            if(microphone.isChecked() && ContextCompat.checkSelfPermission(this,Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)
                audioPermission.launch(Manifest.permission.RECORD_AUDIO);
            else beginRecording();
        });
        stop.setOnClickListener(v -> stopRecording());
        if(ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED) bindCamera();
        else cameraPermission.launch(Manifest.permission.CAMERA);
    }

    private void bindCamera() {
        var future = ProcessCameraProvider.getInstance(this);
        future.addListener(() -> {
            try {
                ProcessCameraProvider provider = future.get();
                Preview p = new Preview.Builder().build();
                p.setSurfaceProvider(preview.getSurfaceProvider());
                Recorder recorder = new Recorder.Builder().setQualitySelector(QualitySelector.from(Quality.HD)).build();
                capture = VideoCapture.withOutput(recorder);
                provider.unbindAll();
                CameraSelector selector = provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) ? CameraSelector.DEFAULT_BACK_CAMERA : CameraSelector.DEFAULT_FRONT_CAMERA;
                provider.bindToLifecycle(this,selector,p,capture);
                start.setEnabled(true); status.setText("Caméra prête.");
            } catch(Exception e) { status.setText("Caméra indisponible : "+e.getClass().getSimpleName()); }
        },ContextCompat.getMainExecutor(this));
    }

    private void beginRecording() {
        if(capture==null || recording!=null || starting) return;
        starting=true; start.setEnabled(false); microphone.setEnabled(false); duration.setEnabled(false);
        long limit = TimeUnit.HOURS.toMillis(duration.getSelectedItemPosition()+2);
        ContentValues values = new ContentValues();
        values.put(MediaStore.Video.Media.DISPLAY_NAME,"DVR_"+new SimpleDateFormat("yyyyMMdd_HHmmss",Locale.US).format(new Date())+".mp4");
        values.put(MediaStore.Video.Media.MIME_TYPE,"video/mp4");
        values.put(MediaStore.Video.Media.RELATIVE_PATH,Environment.DIRECTORY_MOVIES+"/DVRLive");
        MediaStoreOutputOptions options = new MediaStoreOutputOptions.Builder(getContentResolver(),MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            .setContentValues(values).setDurationLimitMillis(limit).build();
        try {
            PendingRecording pending = capture.getOutput().prepareRecording(this,options);
            if(microphone.isChecked()) pending=pending.withAudioEnabled();
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            recording=pending.start(ContextCompat.getMainExecutor(this), event -> {
                if(event instanceof VideoRecordEvent.Start) {
                    starting=false; stop.setEnabled(true); status.setText("Enregistrement en cours…");
                } else if(event instanceof VideoRecordEvent.Status) {
                    long s=TimeUnit.NANOSECONDS.toSeconds(event.getRecordingStats().getRecordedDurationNanos());
                    status.setText(String.format(Locale.US,"Enregistrement : %02d:%02d:%02d",s/3600,(s/60)%60,s%60));
                } else if(event instanceof VideoRecordEvent.Finalize) {
                    VideoRecordEvent.Finalize f=(VideoRecordEvent.Finalize)event;
                    recording=null; starting=false;
                    resetControls();
                    if(!f.hasError() || f.getError()==VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED)
                        status.setText("Vidéo enregistrée dans Films/DVRLive.");
                    else status.setText("Enregistrement interrompu (code "+f.getError()+"). Vérifiez la galerie.");
                }
            });
        } catch(Exception e) {
            recording=null; starting=false; resetControls(); status.setText("Impossible de démarrer : "+e.getClass().getSimpleName());
        }
    }
    private void resetControls() {
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        start.setEnabled(capture!=null); stop.setEnabled(false); microphone.setEnabled(true); duration.setEnabled(true);
    }
    private void stopRecording() {
        if(recording!=null) { stop.setEnabled(false); recording.stop(); }
    }
    @Override protected void onStop() { stopRecording(); super.onStop(); }
}
