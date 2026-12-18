package app.polya.notes;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;

import java.util.ArrayList;
import java.util.List;

/**
 * Fixed-cell grid (or list when columns == 1) whose items can be reordered by dragging.
 * Children carry their key in {@code setTag(String)}. The hierarchy is only rearranged when a drag ends,
 * so the other items simply slide into their new slots while the dragged one follows the finger.
 */
final class ReorderGrid extends ViewGroup {
    interface Listener { void onReorder(List<String> keys); }

    private final int columns, cellHeight, gap;
    private final ArrayList<View> order=new ArrayList<>();
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final int[] where=new int[2];
    private Listener listener;
    private View dragging;
    private int dragIndex;
    private float grabX, grabY, lastX, lastY;
    private ScrollView scroller;

    ReorderGrid(Context context,int columns,int cellHeight,int gap) {
        super(context);
        this.columns=Math.max(1,columns);
        this.cellHeight=cellHeight;
        this.gap=gap;
        setClipChildren(false);
        setClipToPadding(false);
    }

    void setListener(Listener value) { listener=value; }

    private int cellWidth(int total) { return (total-gap*(columns-1))/columns; }

    private boolean rtl() { return getLayoutDirection()==LAYOUT_DIRECTION_RTL; }

    private int slotX(int index,int cellW) {
        int column=index%columns;
        if (rtl()) column=columns-1-column;
        return column*(cellW+gap);
    }

    private int slotY(int index) { return (index/columns)*(cellHeight+gap); }

    @Override protected void onMeasure(int widthSpec,int heightSpec) {
        int width=MeasureSpec.getSize(widthSpec);
        int cellW=cellWidth(width);
        int count=getChildCount();
        for (int i=0;i<count;i++) getChildAt(i).measure(
            MeasureSpec.makeMeasureSpec(cellW,MeasureSpec.EXACTLY),MeasureSpec.makeMeasureSpec(cellHeight,MeasureSpec.EXACTLY));
        int rows=(count+columns-1)/columns;
        setMeasuredDimension(width,rows==0 ? 0 : rows*cellHeight+(rows-1)*gap);
    }

    @Override protected void onLayout(boolean changed,int l,int t,int r,int b) {
        int cellW=cellWidth(r-l);
        for (int i=0;i<getChildCount();i++) {
            int x=slotX(i,cellW), y=slotY(i);
            getChildAt(i).layout(x,y,x+cellW,y+cellHeight);
        }
    }

    void startDrag(View child,float rawX,float rawY) {
        if (dragging!=null) return;
        dragging=child;
        order.clear();
        for (int i=0;i<getChildCount();i++) order.add(getChildAt(i));
        dragIndex=order.indexOf(child);
        getLocationOnScreen(where);
        grabX=rawX-where[0]-child.getLeft();
        grabY=rawY-where[1]-child.getTop();
        lastX=rawX; lastY=rawY;
        child.setTranslationZ(getResources().getDisplayMetrics().density*10);
        child.animate().scaleX(1.03f).scaleY(1.03f).setDuration(120).start();
        child.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        scroller=null;
        for (android.view.ViewParent p=getParent();p!=null;p=p.getParent()) {
            if (p instanceof ScrollView) { scroller=(ScrollView)p; break; }
        }
        if (getParent()!=null) getParent().requestDisallowInterceptTouchEvent(true);
        handler.post(tick);
    }

    private final Runnable tick=new Runnable() {
        @Override public void run() {
            if (dragging==null) return;
            dragTo(lastX,lastY);
            handler.postDelayed(this,16);
        }
    };

    void dragTo(float rawX,float rawY) {
        if (dragging==null) return;
        lastX=rawX; lastY=rawY;
        getLocationOnScreen(where);
        float x=rawX-where[0]-grabX, y=rawY-where[1]-grabY;
        dragging.setTranslationX(x-dragging.getLeft());
        dragging.setTranslationY(y-dragging.getTop());
        int count=order.size();
        int cellW=cellWidth(getWidth());
        float centerX=x+cellW/2f, centerY=y+cellHeight/2f;
        int column=Math.max(0,Math.min(columns-1,(int)(centerX/(cellW+gap))));
        if (rtl()) column=columns-1-column;
        int rows=(count+columns-1)/columns;
        int row=Math.max(0,Math.min(rows-1,(int)(centerY/(cellHeight+gap))));
        int target=Math.min(row*columns+column,count-1);
        if (target!=dragIndex) {
            order.remove(dragging);
            order.add(target,dragging);
            dragIndex=target;
            for (int i=0;i<count;i++) {
                View view=order.get(i);
                if (view==dragging) continue;
                view.animate().translationX(slotX(i,cellW)-view.getLeft()).translationY(slotY(i)-view.getTop()).setDuration(170).start();
            }
        }
        if (scroller!=null) {
            scroller.getLocationOnScreen(where);
            float top=where[1], bottom=where[1]+scroller.getHeight();
            float edge=getResources().getDisplayMetrics().density*72, step=getResources().getDisplayMetrics().density*9;
            if (rawY<top+edge) scroller.scrollBy(0,(int)-step);
            else if (rawY>bottom-edge) scroller.scrollBy(0,(int)step);
        }
    }

    void drop() {
        if (dragging==null) return;
        handler.removeCallbacks(tick);
        View moved=dragging;
        dragging=null;
        int cellW=cellWidth(getWidth());
        ArrayList<View> finalOrder=new ArrayList<>(order);
        moved.animate().translationX(slotX(dragIndex,cellW)-moved.getLeft()).translationY(slotY(dragIndex)-moved.getTop())
            .scaleX(1f).scaleY(1f).setDuration(150).withEndAction(() -> {
                removeAllViews();
                for (View view:finalOrder) {
                    view.animate().cancel();
                    view.setTranslationX(0); view.setTranslationY(0); view.setTranslationZ(0);
                    view.setScaleX(1f); view.setScaleY(1f);
                    addView(view);
                }
                requestLayout();
                if (listener!=null) {
                    ArrayList<String> keys=new ArrayList<>();
                    for (View view:finalOrder) if (view.getTag() instanceof String) keys.add((String)view.getTag());
                    listener.onReorder(keys);
                }
            }).start();
    }
}
