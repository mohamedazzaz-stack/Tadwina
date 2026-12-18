package app.polya.notes;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.UUID;

final class TaskItem {
    static final String EVERYDAY="EVERYDAY", TOMORROW="TOMORROW", TODAY="TODAY", NONE="NONE", DATE="DATE";
    static final int NORMAL=0, HIGH=1;

    String id=UUID.randomUUID().toString();
    String title="";
    String scheduleType=TODAY;
    /** ISO date (YYYY-MM-DD) the task is planned for. */
    String targetDate="";
    boolean isCompleted;
    /** ISO date the task was last ticked; lets Everyday tasks reset on a new day. */
    String lastCompletedDate="";
    /** Optional time of day (HH:mm). */
    String dueTime="";
    /** When true a notification is shown at dueTime. */
    boolean reminder;
    int priority=NORMAL;
    long createdAt=System.currentTimeMillis();

    static boolean validType(String value) {
        return EVERYDAY.equals(value) || TOMORROW.equals(value) || TODAY.equals(value) || NONE.equals(value) || DATE.equals(value);
    }

    JSONObject json() throws JSONException {
        JSONObject row=new JSONObject();
        row.put("id",id);
        row.put("title",title);
        row.put("scheduleType",scheduleType);
        row.put("targetDate",targetDate);
        row.put("isCompleted",isCompleted);
        row.put("lastCompletedDate",lastCompletedDate);
        row.put("dueTime",dueTime);
        row.put("reminder",reminder);
        row.put("priority",priority);
        row.put("createdAt",createdAt);
        return row;
    }

    static TaskItem parse(JSONObject row) throws JSONException {
        TaskItem item=new TaskItem();
        String id=row.getString("id");
        if (id.isEmpty() || id.length()>64) throw new JSONException("Invalid task id");
        item.id=id;
        String title=row.optString("title","");
        item.title=title.length()>2000 ? title.substring(0,2000) : title;
        String type=row.optString("scheduleType",TODAY);
        item.scheduleType=validType(type) ? type : TODAY;
        item.targetDate=row.optString("targetDate","");
        item.isCompleted=row.optBoolean("isCompleted");
        item.lastCompletedDate=row.optString("lastCompletedDate","");
        String time=row.optString("dueTime","");
        item.dueTime=time.matches("\\d{2}:\\d{2}") ? time : "";
        item.reminder=row.optBoolean("reminder") && !item.dueTime.isEmpty();
        item.priority=row.optInt("priority")==HIGH ? HIGH : NORMAL;
        item.createdAt=row.optLong("createdAt",System.currentTimeMillis());
        return item;
    }
}
