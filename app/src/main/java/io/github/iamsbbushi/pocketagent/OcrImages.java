package io.github.iamsbbushi.pocketagent;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.*;

final class OcrImages {
    static Bitmap read(File file)throws Exception{
        if(!file.isFile()||file.length()>8*1024*1024)throw new IOException("OCR 图片不存在或超过 8 MB");
        BitmapFactory.Options bounds=new BitmapFactory.Options();bounds.inJustDecodeBounds=true;BitmapFactory.decodeFile(file.getAbsolutePath(),bounds);
        if(bounds.outWidth<=0||bounds.outHeight<=0||bounds.outWidth>16000||bounds.outHeight>16000)throw new IOException("无效或过大的 OCR 图片");
        BitmapFactory.Options options=new BitmapFactory.Options();while(Math.max(bounds.outWidth,bounds.outHeight)/Math.max(1,options.inSampleSize)>2400)options.inSampleSize=Math.max(1,options.inSampleSize)*2;
        Bitmap bitmap=BitmapFactory.decodeFile(file.getAbsolutePath(),options);if(bitmap==null)throw new IOException("无法解码 OCR 图片");return bitmap;
    }
    static org.json.JSONObject recognize(Context context,VisionOcrClient client,Bitmap original,String focus)throws Exception{
        Bitmap bitmap=original;File temporary=new File(context.getCacheDir(),"vision-ocr-"+java.util.UUID.randomUUID()+".jpg");
        try{int longest=Math.max(bitmap.getWidth(),bitmap.getHeight());if(longest>2000){float ratio=2000f/longest;bitmap=Bitmap.createScaledBitmap(original,Math.max(1,Math.round(original.getWidth()*ratio)),Math.max(1,Math.round(original.getHeight()*ratio)),true);}
            try(FileOutputStream out=new FileOutputStream(temporary)){if(!bitmap.compress(Bitmap.CompressFormat.JPEG,88,out))throw new IOException("无法编码 OCR 图片");}
            return client.recognize(temporary,bitmap.getWidth(),bitmap.getHeight(),focus).put("original_width",original.getWidth()).put("original_height",original.getHeight());
        }finally{if(bitmap!=original)bitmap.recycle();original.recycle();java.nio.file.Files.deleteIfExists(temporary.toPath());}
    }
}
