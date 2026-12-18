package app.polya.notes;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.Build;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public final class ReminderReceiver extends BroadcastReceiver {
    static final String ACTION="app.polya.notes.REMINDER";
    static final String NOTE="reminder_note";
    private static final String CHANNEL="note-reminders", URGENT="important-reminders";
    static final String SNOOZE="app.polya.notes.REMINDER_SNOOZE", DONE="app.polya.notes.REMINDER_DONE", NAG="app.polya.notes.REMINDER_NAG";
    private static final long SNOOZE_MS=TimeUnit.MINUTES.toMillis(10), NAG_MS=TimeUnit.MINUTES.toMillis(15);
    private static final int MAX_NAGS=4;
    private static final ThreadPoolExecutor DELIVERY=new ThreadPoolExecutor(
        0,1,10,TimeUnit.SECONDS,new LinkedBlockingQueue<>());
    private static final long GRACE=TimeUnit.HOURS.toMillis(1);

    static long next(String anchor,int repeat,long after) {
        if (anchor.isEmpty() || repeat<0 || repeat>4) return 0;
        try {
            ZoneId zone=ZoneId.systemDefault();
            LocalDateTime start=LocalDateTime.parse(anchor);
            long first=start.atZone(zone).toInstant().toEpochMilli();
            if (first>after) return first;
            if (repeat==0) return 0;
            LocalDateTime threshold=Instant.ofEpochMilli(after).atZone(zone).toLocalDateTime();
            ChronoUnit unit=repeat==1 ? ChronoUnit.DAYS : repeat==2 ? ChronoUnit.WEEKS :
                repeat==3 ? ChronoUnit.MONTHS : ChronoUnit.YEARS;
            long step=Math.max(0,unit.between(start,threshold));
            LocalDateTime candidate=start.plus(step,unit);
            long time=candidate.atZone(zone).toInstant().toEpochMilli();
            return time>after ? time : start.plus(step+1,unit).atZone(zone).toInstant().toEpochMilli();
        } catch (RuntimeException invalid) { return 0; }
    }

    static boolean active(NotesStore.Note note) {
        return note.state!=NotesStore.TRASH && next(note.reminder,note.repeat,System.currentTimeMillis())>0;
    }

    private static PendingIntent operation(Context context,String id,int flags,long due,NotesStore.Note note) {
        Intent intent=new Intent(context,ReminderReceiver.class).setAction(ACTION)
            .setData(Uri.fromParts("graphite-reminder",id,null)).putExtra("due",due);
        if (note!=null) intent.putExtra("anchor",note.reminder).putExtra("repeat",note.repeat);
        return PendingIntent.getBroadcast(context,0,intent,flags|PendingIntent.FLAG_IMMUTABLE);
    }

    static void cancel(Context context,String id) {
        PendingIntent pending=operation(context,id,PendingIntent.FLAG_NO_CREATE,0,null);
        if (pending!=null) {
            context.getSystemService(AlarmManager.class).cancel(pending);
            pending.cancel();
        }
        acknowledge(context,id);
        delivered(context).edit().remove(id).apply();
    }

    /** Stops follow-up alerts for an important note once the person has seen it. */
    static void acknowledge(Context context,String id) {
        context.getSystemService(NotificationManager.class).cancel(id,1);
        for (String kind:new String[]{NAG}) {
            PendingIntent pending=auxiliary(context,kind,id,0,PendingIntent.FLAG_NO_CREATE);
            if (pending!=null) { context.getSystemService(AlarmManager.class).cancel(pending); pending.cancel(); }
        }
    }

    private static PendingIntent auxiliary(Context context,String action,String id,int count,int flags) {
        Intent intent=new Intent(context,ReminderReceiver.class).setAction(action)
            .setData(Uri.fromParts("tadwina-"+action.substring(action.lastIndexOf('_')+1).toLowerCase(),id,null))
            .putExtra("count",count);
        return PendingIntent.getBroadcast(context,0,intent,flags|PendingIntent.FLAG_IMMUTABLE);
    }

    static void alarm(Context context,PendingIntent pending,long when) {
        AlarmManager alarms=context.getSystemService(AlarmManager.class);
        if (exactAvailable(context)) {
            try { alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,when,pending); return; }
            catch (SecurityException denied) { /* fall back to an inexact alarm */ }
        }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,when,pending);
    }

    private static void scheduleNag(Context context,String id,int count,long delay) {
        PendingIntent pending=auxiliary(context,NAG,id,count,PendingIntent.FLAG_UPDATE_CURRENT);
        alarm(context,pending,System.currentTimeMillis()+delay);
    }

    private static SharedPreferences delivered(Context context) {
        return context.getSharedPreferences("reminder-delivered",Context.MODE_PRIVATE);
    }

    private static String occurrence(NotesStore.Note note,long due) {
        return note.reminder+"|"+note.repeat+"|"+due;
    }

    static boolean exactAvailable(Context context) {
        return Build.VERSION.SDK_INT<31 || context.getSystemService(AlarmManager.class).canScheduleExactAlarms();
    }

    static void schedule(Context context,NotesStore.Note note) {
        if (note.state==NotesStore.TRASH || note.reminder.isEmpty()) { cancel(context,note.id); return; }
        queue(context,note,next(note.reminder,note.repeat,System.currentTimeMillis()));
    }

    static void refresh(Context context) {
        Context app=context.getApplicationContext();
        DELIVERY.execute(() -> reconcile(app));
    }

    private static void reconcile(Context context) {
        try (NotesStore store=new NotesStore(context)) {
            long now=System.currentTimeMillis();
            for (NotesStore.Note note:store.reminderNotes()) {
                long due=next(note.reminder,note.repeat,now-GRACE);
                if (due>0 && due<=now && !occurrence(note,due).equals(delivered(context).getString(note.id,"")))
                    queue(context,note,due);
                else queue(context,note,next(note.reminder,note.repeat,now));
            }
        } catch (Exception failure) {
            android.util.Log.w("Graphite","Could not restore scheduled reminders");
        }
    }

    private static void queue(Context context,NotesStore.Note note,long due) {
        if (due<=0) {
            PendingIntent pending=operation(context,note.id,PendingIntent.FLAG_NO_CREATE,0,null);
            if (pending!=null) pending.cancel();
            return;
        }
        AlarmManager alarms=context.getSystemService(AlarmManager.class);
        PendingIntent pending=operation(context,note.id,PendingIntent.FLAG_UPDATE_CURRENT,due,note);
        if (exactAvailable(context)) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,due,pending);
                return;
            } catch (SecurityException denied) {
                // The special access can be revoked between the check and scheduling.
            }
        }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,due,pending);
    }

    static boolean permitted(Context ctx) {
        return ctx.getSystemService(NotificationManager.class).areNotificationsEnabled()
            && (Build.VERSION.SDK_INT<33 || ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            ==android.content.pm.PackageManager.PERMISSION_GRANTED);
    }

    private static void notify(Context context,String id,boolean important,int count) {
        if (!permitted(context)) return;
        Context localized=AppLanguage.localize(context);
        NotificationManager manager=context.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL,localized.getString(R.string.ui_reminder_generic),
            NotificationManager.IMPORTANCE_DEFAULT));
        if (important) {
            NotificationChannel urgent=new NotificationChannel(URGENT,localized.getString(R.string.important_channel),
                NotificationManager.IMPORTANCE_HIGH);
            urgent.enableVibration(true);
            urgent.setVibrationPattern(new long[]{0,350,200,350});
            manager.createNotificationChannel(urgent);
        }
        Intent open=new Intent(context,MainActivity.class).setAction(ACTION)
            .setData(Uri.fromParts("graphite-reminder",id,null)).putExtra(NOTE,id)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent tap=PendingIntent.getActivity(context,0,open,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder builder=new Notification.Builder(context,important ? URGENT : CHANNEL).setSmallIcon(R.drawable.notification_bell)
            .setContentTitle(localized.getString(important ? R.string.important_title : R.string.launcher_name))
            .setContentText(localized.getString(R.string.ui_reminder_generic))
            .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(tap).setAutoCancel(true);
        if (important) {
            builder.setCategory(Notification.CATEGORY_REMINDER).setOnlyAlertOnce(false);
            builder.addAction(new Notification.Action.Builder(null,localized.getString(R.string.important_snooze),
                auxiliary(context,SNOOZE,id,0,PendingIntent.FLAG_UPDATE_CURRENT)).build());
            builder.addAction(new Notification.Action.Builder(null,localized.getString(R.string.important_done),
                auxiliary(context,DONE,id,0,PendingIntent.FLAG_UPDATE_CURRENT)).build());
        }
        manager.notify(id,1,builder.build());
        // Important notes keep reminding every 15 minutes (up to four times) until they are opened or marked done.
        if (important && count<MAX_NAGS) scheduleNag(context,id,count+1,NAG_MS);
    }

    private static void finishOccurrence(Context context,NotesStore.Note note,long due,long now) {
        String occurrence=occurrence(note,due);
        if (permitted(context) && !occurrence.equals(delivered(context).getString(note.id,""))) {
            notify(context,note.id,note.important,0);
            delivered(context).edit().putString(note.id,occurrence).apply();
        }
        queue(context,note,next(note.reminder,note.repeat,now));
    }

    private static void auxiliaryReceived(Context app,Intent intent) throws Exception {
        Uri uri=intent.getData();
        if (uri==null) return;
        String id=NotesStore.uuid(uri.getSchemeSpecificPart());
        String action=intent.getAction();
        if (DONE.equals(action)) { acknowledge(app,id); return; }
        if (SNOOZE.equals(action)) {
            app.getSystemService(NotificationManager.class).cancel(id,1);
            scheduleNag(app,id,1,SNOOZE_MS);
            return;
        }
        try (NotesStore store=new NotesStore(app)) {
            NotesStore.Note note=store.byId(id);
            if (note==null || note.state==NotesStore.TRASH || !note.important) { acknowledge(app,id); return; }
            notify(app,id,true,intent.getIntExtra("count",1));
        }
    }

    @Override public void onReceive(Context context,Intent intent) {
        Context app=context.getApplicationContext();
        PendingResult result=goAsync();
        DELIVERY.execute(() -> {
            try {
                String received=intent.getAction();
                if (TaskReminders.ACTION.equals(received) || TaskReminders.DONE.equals(received)) {
                    Uri task=intent.getData();
                    if (task!=null) {
                        if (TaskReminders.ACTION.equals(received)) TaskReminders.fire(app,task.getSchemeSpecificPart());
                        else TaskReminders.complete(app,task.getSchemeSpecificPart());
                    }
                    return;
                }
                if (NoteNotifications.ACTION.equals(received)) {
                    Uri target=intent.getData();
                    if (target!=null) NoteNotifications.unpin(app,NotesStore.uuid(target.getSchemeSpecificPart()));
                    return;
                }
                if (SNOOZE.equals(received) || NAG.equals(received) || DONE.equals(received)) {
                    auxiliaryReceived(app,intent);
                    return;
                }
                if (!ACTION.equals(received)) {
                    reconcile(app);
                    NoteNotifications.restore(app);
                    TaskReminders.restore(app);
                    return;
                }
                try (NotesStore store=new NotesStore(app)) {
                    Uri uri=intent.getData();
                    if (uri==null) return;
                    String id=NotesStore.uuid(uri.getSchemeSpecificPart());
                    NotesStore.Note note=store.byId(id);
                    if (note==null || note.state==NotesStore.TRASH) { cancel(app,id); return; }
                    long due=intent.getLongExtra("due",0), now=System.currentTimeMillis();
                    String anchor=intent.getStringExtra("anchor");
                    // An alarm from the previous release can still be registered after an update.
                    if (anchor!=null && (!note.reminder.equals(anchor) || note.repeat!=intent.getIntExtra("repeat",-1))) return;
                    if (due<=0 || next(note.reminder,note.repeat,due-1)!=due) return;
                    if (due>now) { queue(app,note,due); return; }
                    finishOccurrence(app,note,due,now);
                    // One idle wake-up can deliver reminders already due for other notes.
                    for (NotesStore.Note waiting:store.reminderNotes()) {
                        if (id.equals(waiting.id)) continue;
                        long ready=next(waiting.reminder,waiting.repeat,now-GRACE);
                        if (ready>0 && ready<=now && !occurrence(waiting,ready).equals(delivered(app).getString(waiting.id,"")))
                            finishOccurrence(app,waiting,ready,now);
                    }
                }
            } catch (Exception ignored) {
                android.util.Log.w("Graphite","Could not process reminder");
            } finally { result.finish(); }
        });
    }
}
