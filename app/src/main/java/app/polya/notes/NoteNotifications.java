package app.polya.notes;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;

import java.util.HashSet;
import java.util.Set;

/** Keeps selected notes pinned in the notification shade as quick-access, ongoing notifications. */
final class NoteNotifications {
    static final String ACTION="app.polya.notes.OPEN_PINNED";
    private static final String CHANNEL="pinned-notes", PREFS="pinned-notes", IDS="ids";
    private static final int NOTIFICATION=2;

    private NoteNotifications() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS,Context.MODE_PRIVATE);
    }

    static boolean isPinned(Context context,String id) {
        return prefs(context).getStringSet(IDS,new HashSet<>()).contains(id);
    }

    /** Protected notes are never shown in the shade because their text is encrypted. */
    static boolean canPin(NotesStore.Note note) {
        return !note.protectedNote() && !note.locked() && note.state==NotesStore.ACTIVE;
    }

    static boolean pin(Context context,NotesStore.Note note) {
        if (!canPin(note) || !ReminderReceiver.permitted(context)) return false;
        Set<String> ids=new HashSet<>(prefs(context).getStringSet(IDS,new HashSet<>()));
        ids.add(note.id);
        prefs(context).edit().putStringSet(IDS,ids).apply();
        post(context,note);
        return true;
    }

    static void unpin(Context context,String id) {
        Set<String> ids=new HashSet<>(prefs(context).getStringSet(IDS,new HashSet<>()));
        if (ids.remove(id)) prefs(context).edit().putStringSet(IDS,ids).apply();
        context.getSystemService(NotificationManager.class).cancel(id,NOTIFICATION);
    }

    /** Re-posts or removes the notification after a note changed. */
    static void refresh(Context context,NotesStore.Note note) {
        if (!isPinned(context,note.id)) return;
        if (!canPin(note)) unpin(context,note.id);
        else post(context,note);
    }

    /** Notifications are cleared by a reboot, so bring the pinned ones back. */
    static void restore(Context context) {
        Set<String> ids=new HashSet<>(prefs(context).getStringSet(IDS,new HashSet<>()));
        if (ids.isEmpty()) return;
        try (NotesStore store=new NotesStore(context)) {
            for (String id:ids) {
                NotesStore.Note note=store.byId(id);
                if (note==null || !canPin(note)) unpin(context,id);
                else post(context,note);
            }
        } catch (RuntimeException failure) {
            android.util.Log.w("Tadwina","Could not restore pinned notes");
        }
    }

    private static void post(Context context,NotesStore.Note note) {
        if (!ReminderReceiver.permitted(context)) return;
        Context localized=AppLanguage.localize(context);
        NotificationManager manager=context.getSystemService(NotificationManager.class);
        NotificationChannel channel=new NotificationChannel(CHANNEL,localized.getString(R.string.pinned_channel),
            NotificationManager.IMPORTANCE_LOW);
        channel.setShowBadge(false);
        manager.createNotificationChannel(channel);
        Intent open=new Intent(context,MainActivity.class).setAction(ReminderReceiver.ACTION)
            .setData(Uri.fromParts("graphite-reminder",note.id,null)).putExtra(ReminderReceiver.NOTE,note.id)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent tap=PendingIntent.getActivity(context,0,open,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        Intent remove=new Intent(context,ReminderReceiver.class).setAction(ACTION)
            .setData(Uri.fromParts("tadwina-unpin",note.id,null));
        PendingIntent unpin=PendingIntent.getBroadcast(context,0,remove,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        String title=note.title.trim().isEmpty() ? localized.getString(R.string.ui_untitled) : note.title.trim();
        String body=note.body.trim().replaceAll("\\s+"," ");
        if (body.length()>240) body=body.substring(0,239)+"…";
        Notification.Builder builder=new Notification.Builder(context,CHANNEL)
            .setSmallIcon(R.drawable.notification_bell)
            .setContentTitle(title)
            .setContentText(body.isEmpty() ? localized.getString(R.string.ui_no_text) : body)
            .setStyle(new Notification.BigTextStyle().bigText(body.isEmpty() ? localized.getString(R.string.ui_no_text) : body))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(tap)
            .addAction(new Notification.Action.Builder(null,localized.getString(R.string.pinned_remove),unpin).build());
        manager.notify(note.id,NOTIFICATION,builder.build());
    }
}
