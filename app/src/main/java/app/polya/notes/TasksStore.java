package app.polya.notes;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/** Offline task list kept in tasks.json inside the app's private files directory. */
final class TasksStore {
    private static final int LIMIT=4*1024*1024;
    private final File file;
    private final Context context;
    final ArrayList<TaskItem> items=new ArrayList<>();

    TasksStore(Context context) {
        this.context=context.getApplicationContext();
        file=new File(context.getFilesDir(),"tasks.json");
    }

    static String today() { return LocalDate.now().toString(); }
    static String tomorrow() { return LocalDate.now().plusDays(1).toString(); }

    void load() {
        items.clear();
        if (!file.isFile()) return;
        try (InputStream in=new FileInputStream(file)) {
            items.addAll(parse(in));
        } catch (IOException|JSONException error) {
            Log.w("Tadwina","Unable to read tasks");
        }
    }

    private static ArrayList<TaskItem> parse(InputStream in) throws IOException, JSONException {
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        byte[] buffer=new byte[8192];
        int total=0;
        for (int read; (read=in.read(buffer))!=-1;) {
            total+=read;
            if (total>LIMIT) throw new IOException("Tasks file too large");
            bytes.write(buffer,0,read);
        }
        JSONObject root=new JSONObject(new String(bytes.toByteArray(),StandardCharsets.UTF_8));
        JSONArray rows=root.optJSONArray("tasks");
        ArrayList<TaskItem> result=new ArrayList<>();
        if (rows!=null) for (int i=0;i<rows.length();i++) {
            try { result.add(TaskItem.parse(rows.getJSONObject(i))); }
            catch (JSONException skipped) {}
        }
        return result;
    }

    /**
     * Daily maintenance: Everyday tasks ticked before today become unticked again, and
     * Tomorrow tasks whose date has arrived are promoted to Today.
     */
    boolean rollover() {
        String today=today();
        boolean changed=false;
        for (TaskItem item:items) {
            if (TaskItem.EVERYDAY.equals(item.scheduleType)) {
                if (item.isCompleted && item.lastCompletedDate.compareTo(today)<0) {
                    item.isCompleted=false;
                    changed=true;
                }
            } else if (TaskItem.TOMORROW.equals(item.scheduleType) || TaskItem.DATE.equals(item.scheduleType)) {
                if (item.targetDate.isEmpty() || item.targetDate.compareTo(today)<=0) {
                    // The date stays, so a task that was never done is recognised as unfinished later.
                    item.scheduleType=TaskItem.TODAY;
                    if (item.targetDate.isEmpty()) item.targetDate=today;
                    changed=true;
                }
            }
        }
        return changed;
    }

    private byte[] serialize() throws IOException {
        try {
            JSONArray rows=new JSONArray();
            for (TaskItem item:items) rows.put(item.json());
            JSONObject root=new JSONObject();
            root.put("version",1);
            root.put("tasks",rows);
            return root.toString().getBytes(StandardCharsets.UTF_8);
        } catch (JSONException error) { throw new IOException("Could not encode tasks",error); }
    }

    void save() throws IOException {
        byte[] data=serialize();
        File temporary=new File(file.getParentFile(),"tasks.json.tmp");
        try (FileOutputStream out=new FileOutputStream(temporary)) {
            out.write(data);
            out.getFD().sync();
        }
        if (!temporary.renameTo(file)) {
            file.delete();
            if (!temporary.renameTo(file)) throw new IOException("Could not save tasks");
        }
        NotesStore.bumpRevision(context);
        TasksWidget.refresh(context);
    }

    static final int TODAY_SECTION=0, UPCOMING_SECTION=1, DONE_SECTION=2, UNFINISHED_SECTION=3;

    /** Which of the three page sections a task belongs to. */
    static int section(TaskItem item,String today) {
        if (item.isCompleted) return DONE_SECTION;
        if (TaskItem.EVERYDAY.equals(item.scheduleType)) return TODAY_SECTION;
        if (!item.targetDate.isEmpty() && item.targetDate.compareTo(today)>0) return UPCOMING_SECTION;
        if (!item.targetDate.isEmpty() && item.targetDate.compareTo(today)<0) return UNFINISHED_SECTION;
        return TODAY_SECTION;
    }

    void exportTo(OutputStream out) throws IOException { out.write(serialize()); out.flush(); }

    /** Merges tasks from an exported file. Returns how many tasks were added or updated. */
    int importFrom(InputStream in) throws IOException, JSONException {
        ArrayList<TaskItem> incoming=parse(in);
        Map<String,TaskItem> existing=new HashMap<>();
        for (TaskItem item:items) existing.put(item.id,item);
        int count=0;
        for (TaskItem item:incoming) {
            TaskItem current=existing.get(item.id);
            if (current==null) items.add(item);
            else items.set(items.indexOf(current),item);
            count++;
        }
        rollover();
        save();
        return count;
    }
}
