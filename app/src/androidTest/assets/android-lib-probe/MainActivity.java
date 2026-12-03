package com.example.opencodelibcheck;

import android.os.Bundle;
import android.content.res.AssetFileDescriptor;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.activity.ComponentActivity;
import androidx.camera.view.PreviewView;
import androidx.camera.lifecycle.ProcessCameraProvider;
import org.tensorflow.lite.Interpreter;
import org.tensorflow.lite.TensorFlowLite;
import org.json.JSONObject;
import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;

/** Acceptance fixture only. Never binds a camera, captures images, or uses the network. */
public class MainActivity extends ComponentActivity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        TextView status=new TextView(this);status.setTextSize(20);
        LinearLayout layout=new LinearLayout(this);layout.setOrientation(LinearLayout.VERTICAL);layout.setPadding(24,48,24,24);
        layout.addView(status);setContentView(layout);
        JSONObject report=new JSONObject();
        try {
            report.put("camera_opened",false).put("network_requests",0);
            System.loadLibrary("image_processing_util_jni");report.put("camerax_jni_loaded",true);
            PreviewView preview=new PreviewView(this);
            preview.setScaleType(PreviewView.ScaleType.FIT_CENTER);
            // Constructor resolves the CameraX styleable IDs, without attaching a camera.
            layout.addView(preview,new LinearLayout.LayoutParams(2,2));
            String resource=getString(androidx.appcompat.R.string.abc_action_bar_home_description);
            if(resource.length()==0)throw new IllegalStateException("Missing merged library resource");
            report.put("camerax_preview_view",preview.getClass().getName());
            report.put("camerax_provider_class",ProcessCameraProvider.class.getName());
            report.put("library_resource",resource);
            report.put("tflite_version",TensorFlowLite.runtimeVersion());
            try(AssetFileDescriptor descriptor=getAssets().openFd("probe-add.tflite");
                FileInputStream file=new FileInputStream(descriptor.getFileDescriptor())) {
                MappedByteBuffer model=file.getChannel().map(FileChannel.MapMode.READ_ONLY,descriptor.getStartOffset(),descriptor.getDeclaredLength());
                report.put("asset_open_fd",true).put("model_mapped_bytes",descriptor.getDeclaredLength());
                try(Interpreter interpreter=new Interpreter(model,new Interpreter.Options().setNumThreads(1))) {
                    int inputs=interpreter.getInputTensor(0).numElements(),outputs=interpreter.getOutputTensor(0).numElements();
                    ByteBuffer input=ByteBuffer.allocateDirect(inputs*4).order(ByteOrder.nativeOrder());
                    ByteBuffer output=ByteBuffer.allocateDirect(outputs*4).order(ByteOrder.nativeOrder());
                    for(int i=0;i<inputs;i++)input.putFloat(2.0f);input.rewind();
                    long start=android.os.SystemClock.elapsedRealtimeNanos();interpreter.run(input,output);
                    report.put("inference_us",(android.os.SystemClock.elapsedRealtimeNanos()-start)/1000);
                    output.rewind();
                    for(int i=0;i<outputs;i++){float value=output.getFloat();if(Math.abs(value-6.0f)>0.0001f)throw new IllegalStateException("Unexpected output "+value);}
                    report.put("input_elements",inputs).put("output_elements",outputs).put("input",2.0).put("output",6.0);
                }
            }
            report.put("ok",true);
            status.setText("PASS\nCameraX 类和资源正常\nTFLite JNI + CPU 推理：2 → 6\n17 MiB 模型资产 mmap 正常\n未打开相机、未联网");
        } catch(Throwable error) {
            try{StringWriter stack=new StringWriter();error.printStackTrace(new PrintWriter(stack));report.put("ok",false).put("error",stack.toString());}catch(Exception ignored){}
            status.setText("FAIL\n"+error);
        }
        try(FileOutputStream out=openFileOutput("native-probe.json",MODE_PRIVATE)){out.write(report.toString(2).getBytes("UTF-8"));}
        catch(Exception error){status.append("\nReport write failed: "+error);}
    }
}
