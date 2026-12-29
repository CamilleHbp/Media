package ac.mdiq.podcini.storage.library;

import android.database.Cursor;
import android.database.MatrixCursor;
import android.os.*;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsProvider;
import android.content.Intent;
import java.io.*;
import java.nio.*;
import java.util.*;

/** Java is intentional: a separately running test provider has no target APK Kotlin runtime. */
public class FolderTestProvider extends DocumentsProvider {
    private boolean fail = false, readOnly = false;
    private volatile boolean loading, failOpen;
    private final java.util.concurrent.atomic.AtomicInteger reads = new java.util.concurrent.atomic.AtomicInteger();
    private volatile int readDelay = 0;
    private File root() { File f = new File(getContext().getFilesDir(), "folder-fixtures"); f.mkdirs(); return f; }
    private File file(String id) { return id.equals("root") ? root() : new File(root(), id.substring(5)); }
    private static final String[] COLUMNS = {"document_id", "_display_name", "mime_type", "_size", "last_modified", "flags"};
    @Override public boolean onCreate() { return true; }
    @Override public Cursor queryRoots(String[] projection) {
        MatrixCursor c = new MatrixCursor(new String[]{"root_id", "document_id", "title", "flags"}); c.addRow(new Object[]{"root", "root", "Test library", 0}); return c;
    }
    private void row(MatrixCursor cursor, String id) throws FileNotFoundException {
        File f = file(id); if (!f.exists()) throw new FileNotFoundException(id);
        Map<String,Object> v = new HashMap<>(); v.put("document_id", id); v.put("_display_name", f.getName());
        v.put("mime_type", f.isDirectory() ? DocumentsContract.Document.MIME_TYPE_DIR : f.getName().endsWith(".wav") ? "audio/wav" : "application/octet-stream");
        v.put("_size", f.length()); v.put("last_modified", f.lastModified());
        v.put("flags", readOnly ? 0 : DocumentsContract.Document.FLAG_SUPPORTS_WRITE | DocumentsContract.Document.FLAG_SUPPORTS_DELETE | DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE);
        MatrixCursor.RowBuilder row = cursor.newRow(); for (String column : cursor.getColumnNames()) row.add(v.get(column));
    }
    @Override public Cursor queryDocument(String id, String[] projection) throws FileNotFoundException {
        MatrixCursor c = new MatrixCursor(projection == null ? COLUMNS : projection); row(c,id); return c;
    }
    @Override public Cursor queryChildDocuments(String id, String[] projection, String order) throws FileNotFoundException {
        if (fail) throw new FileNotFoundException("Injected listing failure");
        MatrixCursor c = new MatrixCursor(projection == null ? COLUMNS : projection);
        if (loading && id.endsWith("/Night")) {
            Bundle extras = new Bundle();
            extras.putBoolean(DocumentsContract.EXTRA_LOADING, true);
            c.setExtras(extras);
            return c;
        }
        File[] files = file(id).listFiles(); if (files != null) for (File f : files) row(c,id+"/"+f.getName()); return c;
    }
    @Override public ParcelFileDescriptor openDocument(String id,String mode,CancellationSignal signal) throws FileNotFoundException {
        if (failOpen) throw new FileNotFoundException("Injected transient open failure");
        if ("r".equals(mode)) reads.incrementAndGet();
        if (readDelay > 0) SystemClock.sleep(readDelay);
        return ParcelFileDescriptor.open(file(id), ParcelFileDescriptor.parseMode(mode));
    }
    @Override public boolean isChildDocument(String parent, String child) { return child.startsWith(parent+"/"); }
    @Override public String createDocument(String parent,String mime,String name) throws FileNotFoundException {
        if (readOnly) throw new FileNotFoundException("Read only");
        String id = parent+"/"+name;
        try { if (mime.equals(DocumentsContract.Document.MIME_TYPE_DIR)) file(id).mkdirs(); else file(id).createNewFile(); }
        catch (IOException e) { throw new FileNotFoundException(e.getMessage()); } return id;
    }
    private void remove(File f) { File[] children=f.listFiles(); if(children!=null) for(File child:children) remove(child); f.delete(); }
    @Override public void deleteDocument(String id) throws FileNotFoundException { if (readOnly) throw new FileNotFoundException(); remove(file(id)); }
    @Override public Bundle call(String authority,String method,String arg,Bundle extras) {
        if (method.equals("seed")) {
            remove(root()); root().mkdirs(); new File(root(),"Music/Night").mkdirs(); new File(root(),"Empty").mkdirs();
            byte[] bytes = ByteBuffer.allocate(2044).order(ByteOrder.LITTLE_ENDIAN).put("RIFF".getBytes()).putInt(2036).put("WAVEfmt ".getBytes()).putInt(16)
                .putShort((short)1).putShort((short)1).putInt(8000).putInt(16000).putShort((short)2).putShort((short)16).put("data".getBytes()).putInt(2000).array();
            try(FileOutputStream out=new FileOutputStream(new File(root(),"Music/Night/Track.wav"))) { out.write(bytes); }
            catch(IOException e) { throw new IllegalStateException(e); }
            fail=false; failOpen=false; loading=false; readOnly=false; readDelay=0;
            Uri uri=DocumentsContract.buildTreeDocumentUri(authority,"root");
            long token=Binder.clearCallingIdentity();
            try { getContext().grantUriPermission(arg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION); }
            finally { Binder.restoreCallingIdentity(token); }
            token=Binder.clearCallingIdentity();
            try { getContext().grantUriPermission(arg, DocumentsContract.buildTreeDocumentUri(authority,"root/Music"), Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION); }
            finally { Binder.restoreCallingIdentity(token); }
            Bundle result=new Bundle(); result.putString("uri",uri.toString()); return result;
        }
        if (method.equals("readCount")) {
            Bundle result = new Bundle();
            result.putInt("count", reads.getAndSet(0));
            return result;
        }
        if (method.equals("touchTrack")) {
            File track = file("root/Music/Night/Track.wav");
            if (!track.setLastModified(track.lastModified() + 10000)) throw new IllegalStateException("Cannot touch fixture");
            return new Bundle();
        }
        if(method.equals("many")) {
            try {
                byte[] data = java.nio.file.Files.readAllBytes(new File(root(),"Music/Night/Track.wav").toPath());
                for (int i=1; i<=Integer.parseInt(arg); i++)
                    java.nio.file.Files.write(new File(root(),"Music/Night/Track "+i+".wav").toPath(),data);
            } catch(IOException e) { throw new IllegalStateException(e); }
            return new Bundle();
        }
        if(method.equals("failOpen")) { failOpen=Boolean.parseBoolean(arg); return new Bundle(); }
        if(method.equals("loading")) { loading=Boolean.parseBoolean(arg); return new Bundle(); }
        if(method.equals("readDelay")) { readDelay=Integer.parseInt(arg); return new Bundle(); }
        if(method.equals("fail")) { fail="true".equals(arg); return new Bundle(); }
        if(method.equals("readonly")) { readOnly="true".equals(arg); return new Bundle(); }
        if(method.equals("removeMedia")) { new File(root(),"Music/Night/Track.wav").delete(); return new Bundle(); }
        return super.call(authority,method,arg,extras);
    }
}
