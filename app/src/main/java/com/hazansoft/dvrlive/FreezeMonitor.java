package com.hazansoft.dvrlive;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.Build;
import java.io.*;
import java.util.concurrent.atomic.AtomicLong;

final class FreezeMonitor {
    static volatile String phase="Repos";
    private static boolean started;
    static synchronized void start(Context context){
        if(started)return;started=true;
        Context app=context.getApplicationContext();
        Handler main=new Handler(Looper.getMainLooper());
        AtomicLong beat=new AtomicLong(SystemClock.uptimeMillis());
        main.post(new Runnable(){public void run(){beat.set(SystemClock.uptimeMillis());main.postDelayed(this,1000);}});
        Thread worker=new Thread(()->{
            boolean reported=false;
            while(!Thread.currentThread().isInterrupted()){
                try{Thread.sleep(2000);}catch(InterruptedException e){return;}
                long delay=SystemClock.uptimeMillis()-beat.get();
                if(delay>8000&&!reported){
                    reported=true;
                    StringBuilder b=new StringBuilder("DVR Live 0.3.3\nAndroid "+Build.VERSION.RELEASE+"\nPhase : "+phase+"\nBlocage interface : "+delay+" ms\n");
                    for(StackTraceElement line:Looper.getMainLooper().getThread().getStackTrace())b.append(line).append('\n');
                    try(FileOutputStream out=app.openFileOutput("freeze.txt",Context.MODE_PRIVATE)){out.write(b.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));}catch(IOException ignored){}
                }else if(delay<3000)reported=false;
            }
        },"DVR-FreezeMonitor");
        worker.setDaemon(true);worker.start();
    }
    static String read(Context context){
        try(FileInputStream in=context.openFileInput("freeze.txt")){return new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);}
        catch(IOException e){return "Aucun blocage du fil principal détecté depuis l’installation de ce diagnostic.";}
    }
}
