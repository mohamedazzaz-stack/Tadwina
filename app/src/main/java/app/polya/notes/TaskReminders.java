package app.polya.notes;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;

/** Alarms and notifications for tasks that have a time and the reminder switch turned on. */
final class TaskReminders {
    static final String ACTION="app.polya.notes.TASK_ALARM", DONE="app.polya.notes.TASK_DONE";
    private static final String CHANNEL="task-reminders";
    private static final int NOTIFICATION=3;

    private TaskReminders() {}

    private static PendingIntent pending(Context context,String action,String id,int flags) {
        Intent intent=new Intent(context,ReminderReceiver.class).setAction(action)
            .setData(Uri.fromParts("tadwina-"+(action.equals(ACTION) ? "task" : "taskdone"),id,null));
        return PendingIntent.getBroadcast(context,0,intent,flags|PendingIntent.FLAG_IMMUTABLE);
    }

    /** Next moment the reminder should fire, or 0 when none is due. */
    static long next(TaskItem task) {
        if (!task.reminder || task.dueTime.isEmpty()) return 0;
        try {
            LocalTime time=LocalTime.parse(task.dueTime);
            LocalDate today=LocalDate.now();
            LocalDate date;
            if (TaskItem.EVERYDAY.equals(task.scheduleType)) {
                date=today;
                boolean doneToday=task.isCompleted && task.lastCompletedDate.equals(today.toString());
                if (doneToday || LocalDateTime.of(today,time).isBefore(LocalDateTime.now())) date=today.plusDays(1);
            } else {
                if (task.isCompleted) return 0;
                date=task.targetDate.isEmpty() ? today : LocalDate.parse(task.targetDate);
            }
            return date.atTime(time).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        } catch (DateTimeParseException invalid) { return 0; }
    }

    static void schedule(Context context,TaskItem task) {
        cancelAlarm(context,task.id);
        long when=next(task);
        if (when<=System.currentTimeMillis()) return;
        ReminderReceiver.alarm(context,pending(context,ACTION,task.id,PendingIntent.FLAG_UPDATE_CURRENT),when);
    }

    private static void cancelAlarm(Context context,String id) {
        PendingIntent existing=pending(context,ACTION,id,PendingIntent.FLAG_NO_CREATE);
        if (existing!=null) {
            context.getSystemService(AlarmManager.class).cancel(existing);
            existing.cancel();
        }
    }

    static void cancelNotification(Context context,String id) {
        context.getSystemService(NotificationManager.class).cancel(id,NOTIFICATION);
    }

    static void cancel(Context context,String id) {
        cancelAlarm(context,id);
        cancelNotification(context,id);
    }

    static void restore(Context context) {
        TasksStore store=new TasksStore(context);
        store.load();
        for (TaskItem task:store.items) schedule(context,task);
    }

    static void fire(Context context,String id) {
        TasksStore store=new TasksStore(context);
        store.load();
        store.rollover();
        for (TaskItem task:store.items) {
            if (!task.id.equals(id)) continue;
            boolean everyday=TaskItem.EVERYDAY.equals(task.scheduleType);
            if (!task.isCompleted) post(context,task);
            if (everyday) schedule(context,task);
            return;
        }
    }

    static void complete(Context context,String id) {
        TasksStore store=new TasksStore(context);
        store.load();
        for (TaskItem task:store.items) {
            if (!task.id.equals(id)) continue;
            task.isCompleted=true;
            task.lastCompletedDate=TasksStore.today();
            try { store.save(); } catch (java.io.IOException failed) { /* keep the notification */ return; }
            cancel(context,id);
            if (TaskItem.EVERYDAY.equals(task.scheduleType)) schedule(context,task);
            return;
        }
    }

    private static void post(Context context,TaskItem task) {
        if (!ReminderReceiver.permitted(context)) return;
        Context localized=AppLanguage.localize(context);
        NotificationManager manager=context.getSystemService(NotificationManager.class);
        NotificationChannel channel=new NotificationChannel(CHANNEL,localized.getString(R.string.tasks_channel),NotificationManager.IMPORTANCE_HIGH);
        manager.createNotificationChannel(channel);
        PendingIntent open=PendingIntent.getActivity(context,0,new Intent(context,TasksActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder builder=new Notification.Builder(context,CHANNEL)
            .setSmallIcon(R.drawable.notification_bell)
            .setContentTitle(task.title)
            .setContentText(localized.getString(R.string.tasks_reminder_text))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(open)
            .addAction(new Notification.Action.Builder(null,localized.getString(R.string.important_done),
                pending(context,DONE,task.id,PendingIntent.FLAG_UPDATE_CURRENT)).build());
        manager.notify(task.id,NOTIFICATION,builder.build());
    }
}
