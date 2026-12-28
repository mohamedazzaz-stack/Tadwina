package app.polya.notes;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.widget.RemoteViews;
import android.widget.RemoteViewsService;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Home-screen to-do list: shows open tasks and lets the person tick them off without opening the app. */
public final class TasksWidget extends AppWidgetProvider {
    static final String TOGGLE="app.polya.notes.TASKS_WIDGET_TOGGLE", TASK="task";

    /** Called whenever tasks change inside the app so the widget stays in sync. */
    static void refresh(Context context) {
        AppWidgetManager manager=AppWidgetManager.getInstance(context);
        int[] ids=manager.getAppWidgetIds(new ComponentName(context,TasksWidget.class));
        if (ids.length==0) return;
        manager.notifyAppWidgetViewDataChanged(ids,R.id.tasks_list);
        for (int id:ids) manager.updateAppWidget(id,views(context,id));
    }

    static RemoteViews views(Context context,int id) {
        Context localized=AppLanguage.localize(context);
        RemoteViews views=new RemoteViews(context.getPackageName(),R.layout.widget_tasks);
        views.setTextViewText(R.id.tasks_title,localized.getString(R.string.tasks_title));
        views.setTextViewText(R.id.tasks_empty,localized.getString(R.string.widget_tasks_empty));
        Intent service=new Intent(context,Service.class).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,id);
        service.setData(Uri.parse(service.toUri(Intent.URI_INTENT_SCHEME)));
        views.setRemoteAdapter(R.id.tasks_list,service);
        views.setEmptyView(R.id.tasks_list,R.id.tasks_empty);
        Intent toggle=new Intent(context,TasksWidget.class).setAction(TOGGLE);
        views.setPendingIntentTemplate(R.id.tasks_list,PendingIntent.getBroadcast(context,0,toggle,
            PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_MUTABLE));
        PendingIntent open=PendingIntent.getActivity(context,0,new Intent(context,TasksActivity.class),
            PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        views.setOnClickPendingIntent(R.id.tasks_title,open);
        return views;
    }

    @Override public void onUpdate(Context context,AppWidgetManager manager,int[] ids) {
        for (int id:ids) manager.updateAppWidget(id,views(context,id));
    }

    @Override public void onReceive(Context context,Intent intent) {
        super.onReceive(context,intent);
        if (!TOGGLE.equals(intent.getAction())) return;
        String id=intent.getStringExtra(TASK);
        if (id==null) return;
        TasksStore store=new TasksStore(context);
        store.load();
        store.rollover();
        for (TaskItem task:store.items) {
            if (!task.id.equals(id)) continue;
            task.isCompleted=true;
            task.lastCompletedDate=TasksStore.today();
            try { store.save(); } catch (IOException failed) { return; }
            TaskReminders.cancelNotification(context,task.id);
            TaskReminders.schedule(context,task);
            break;
        }
        refresh(context);
    }

    /** Supplies the rows of the widget list. */
    public static final class Service extends RemoteViewsService {
        @Override public RemoteViewsFactory onGetViewFactory(Intent intent) { return new Factory(getApplicationContext()); }
    }

    private static final class Factory implements RemoteViewsService.RemoteViewsFactory {
        private final Context context;
        private final List<TaskItem> rows=new ArrayList<>();

        Factory(Context context) { this.context=context; }

        @Override public void onCreate() { load(); }
        @Override public void onDataSetChanged() { load(); }
        @Override public void onDestroy() { rows.clear(); }

        private void load() {
            rows.clear();
            TasksStore store=new TasksStore(context);
            store.load();
            store.rollover();
            String today=TasksStore.today();
            List<TaskItem> open=new ArrayList<>();
            for (TaskItem task:store.items) {
                int section=TasksStore.section(task,today);
                if (section==TasksStore.TODAY_SECTION || section==TasksStore.UNFINISHED_SECTION) open.add(task);
            }
            open.sort((first,second) -> {
                if (first.priority!=second.priority) return Integer.compare(second.priority,first.priority);
                int byTime=first.dueTime.compareTo(second.dueTime);
                return byTime!=0 ? byTime : Long.compare(first.createdAt,second.createdAt);
            });
            rows.addAll(open);
        }

        @Override public int getCount() { return rows.size(); }

        @Override public RemoteViews getViewAt(int position) {
            RemoteViews item=new RemoteViews(context.getPackageName(),R.layout.widget_task_item);
            if (position<0 || position>=rows.size()) return item;
            TaskItem task=rows.get(position);
            item.setTextViewText(R.id.task_title,task.title);
            item.setTextViewText(R.id.task_time,task.dueTime);
            item.setViewVisibility(R.id.task_time,task.dueTime.isEmpty() ? View.GONE : View.VISIBLE);
            Intent fill=new Intent().putExtra(TASK,task.id);
            item.setOnClickFillInIntent(R.id.task_check,fill);
            return item;
        }

        @Override public RemoteViews getLoadingView() { return null; }
        @Override public int getViewTypeCount() { return 1; }
        @Override public long getItemId(int position) { return rows.get(position).id.hashCode(); }
        @Override public boolean hasStableIds() { return true; }
    }
}
