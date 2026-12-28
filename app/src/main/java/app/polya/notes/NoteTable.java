package app.polya.notes;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.Spannable;
import android.text.TextUtils;
import android.text.style.ReplacementSpan;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Tables live in the note body as Markdown pipe rows, so storage, backup and encryption are unchanged. */
final class NoteTable {
    private static boolean isRow(String line) { String s=line.trim(); return s.length()>1 && s.startsWith("|") && s.endsWith("|"); }

    /** Returns {start,end} of the table around the cursor, or null. */
    static int[] find(String text,int cursor) {
        int at=0,start=-1,end=-1;
        for (String line:text.split("\n",-1)) {
            int stop=at+line.length();
            if (isRow(line)) { if (start<0) start=at; end=stop; }
            else {
                if (start>=0 && cursor>=start && cursor<=end) break;
                start=-1;
            }
            at=stop+1;
        }
        return start>=0 && cursor>=start && cursor<=end ? new int[]{start,end} : null;
    }

    static List<List<String>> empty(int rows,int cols) {
        List<List<String>> result=new ArrayList<>();
        for (int r=0;r<rows;r++) result.add(new ArrayList<>(Collections.nCopies(cols,"")));
        return result;
    }

    static List<List<String>> parse(String block) {
        List<List<String>> result=new ArrayList<>();
        int width=1;
        for (String line:block.split("\n")) {
            String s=line.trim();
            if (result.size()==1 && s.matches("[|:\\- ]+") && s.contains("---")) continue;
            List<String> row=new ArrayList<>();
            StringBuilder cell=new StringBuilder();
            for (int i=1;i<s.length();i++) {
                char c=s.charAt(i);
                if (c=='\\' && i+1<s.length() && s.charAt(i+1)=='|') { cell.append('|'); i++; }
                else if (c=='|') { row.add(cell.toString().trim()); cell.setLength(0); }
                else cell.append(c);
            }
            width=Math.max(width,row.size());
            result.add(row);
        }
        for (List<String> row:result) while (row.size()<width) row.add("");
        return result;
    }

    static String write(List<List<String>> cells) {
        StringBuilder out=new StringBuilder();
        for (int r=0;r<cells.size();r++) {
            if (r>0) out.append('\n');
            out.append('|');
            for (String cell:cells.get(r)) out.append(' ').append(cell.replace('\n',' ').replace("|","\\|")).append(" |");
            if (r==0) {
                out.append("\n|");
                for (int c=0;c<cells.get(0).size();c++) out.append(" --- |");
            }
        }
        return out.toString();
    }

    // ------------------------------------------------------------------ plain text (note lists, search, previews)

    /** Table rows as readable text ("a · b") without pipes or separator rows, for places outside the editor. */
    static String plain(String body) {
        if (body.indexOf('|')<0) return body;
        StringBuilder out=new StringBuilder();
        for (String line:body.split("\n",-1)) {
            if (isRow(line)) {
                if (isSeparator(line)) continue;
                StringBuilder joined=new StringBuilder();
                for (String cell:parse(line).get(0)) {
                    if (cell.isEmpty()) continue;
                    if (joined.length()>0) joined.append("  ·  ");
                    joined.append(cell);
                }
                out.append(joined);
            } else out.append(line);
            out.append('\n');
        }
        if (out.length()>0) out.setLength(out.length()-1);
        return out.toString();
    }

    /** For note lists: turns table rows into plain "a   b" lines and drops the Markdown separator rows. */
    static void flatten(android.text.SpannableStringBuilder text) {
        for (int end=text.length();end>=0;) {
            String all=text.toString();
            int start=lineStartOf(all,end);
            int stop=lineEndOf(all,end);
            String line=all.substring(start,stop);
            if (isRow(line)) {
                if (isSeparator(line)) text.delete(start,Math.min(text.length(),stop+1));
                else {
                    StringBuilder joined=new StringBuilder();
                    for (String cell:parse(line).get(0)) {
                        if (cell.isEmpty()) continue;
                        if (joined.length()>0) joined.append("   ");
                        joined.append(cell);
                    }
                    text.replace(start,stop,joined);
                }
            }
            if (start==0) break;
            end=start-1;
        }
    }

    static List<List<String>> withRow(List<List<String>> cells) {
        List<List<String>> result=new ArrayList<>();
        for (List<String> row:cells) result.add(new ArrayList<>(row));
        result.add(new ArrayList<>(Collections.nCopies(cells.get(0).size(),"")));
        return result;
    }

    static List<List<String>> withColumn(List<List<String>> cells) {
        List<List<String>> result=new ArrayList<>();
        for (List<String> row:cells) { List<String> copy=new ArrayList<>(row); copy.add(""); result.add(copy); }
        return result;
    }

    // ------------------------------------------------------------------ drawing

    static final int HIT_NONE=0, HIT_ADD_COLUMN=1, HIT_ADD_ROW=2, HIT_CELL=10;

    private static boolean isSeparator(String line) {
        String s=line.trim();
        return s.matches("[|:\\- ]+") && s.contains("--");
    }

    private static int lineStartOf(String all,int at) {
        int i=all.lastIndexOf('\n',Math.max(0,at)-1);
        return i<0 ? 0 : i+1;
    }

    private static int lineEndOf(String all,int at) {
        int i=all.indexOf('\n',Math.min(at,all.length()));
        return i<0 ? all.length() : i;
    }

    /** Draws pipe rows as a real table inside the note without changing the stored text. */
    static void decorate(Spannable text,Design d,int start,int end) {
        // Long notes: do not copy or scan the whole text unless the edited part can contain a table.
        int low=Math.max(0,Math.min(start,end)-1), high=Math.min(text.length(),Math.max(start,end)+1);
        boolean relevant=text.getSpans(low,high,TableRowSpan.class).length>0;
        for (int i=low;i<high && !relevant;i++) if (text.charAt(i)=='|') relevant=true;
        if (!relevant) return;
        String all=text.toString();
        int from=lineStartOf(all,Math.min(start,all.length()));
        int to=lineEndOf(all,Math.min(Math.max(start,end),all.length()));
        while (from>0) {
            int previous=lineStartOf(all,from-1);
            if (!isRow(all.substring(previous,from-1))) break;
            from=previous;
        }
        while (to<all.length()) {
            int next=lineEndOf(all,to+1);
            if (!isRow(all.substring(to+1,next))) break;
            to=next;
        }
        for (TableRowSpan old:text.getSpans(from,Math.min(all.length(),to+1),TableRowSpan.class)) text.removeSpan(old);
        ArrayList<int[]> block=new ArrayList<>();
        for (int pos=from;pos<=to;) {
            int stop=Math.min(lineEndOf(all,pos),to);
            if (isRow(all.substring(pos,stop))) block.add(new int[]{pos,stop});
            else { apply(text,all,block,d); block.clear(); }
            pos=stop+1;
        }
        apply(text,all,block,d);
    }

    private static void apply(Spannable text,String all,List<int[]> block,Design d) {
        if (block.isEmpty()) return;
        List<List<String>> rows=new ArrayList<>();
        for (int[] line:block) {
            String value=all.substring(line[0],line[1]);
            if (!isSeparator(value)) rows.add(parse(value).get(0));
        }
        if (rows.isEmpty()) return;
        int width=0;
        for (List<String> row:rows) width=Math.max(width,row.size());
        for (List<String> row:rows) while (row.size()<width) row.add("");
        Model model=new Model(rows,d);
        int ordinal=0;
        for (int[] line:block) {
            boolean separator=isSeparator(all.substring(line[0],line[1]));
            if (line[1]>line[0]) {
                boolean last=!separator && ordinal==rows.size()-1;
                boolean separatorBelow=!separator && ordinal==0 && block.indexOf(line)+1<block.size()
                    && isSeparator(all.substring(block.get(block.indexOf(line)+1)[0],block.get(block.indexOf(line)+1)[1]));
                text.setSpan(new TableRowSpan(model,separator ? -1 : ordinal,last,separatorBelow),line[0],line[1],Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (!separator) ordinal++;
        }
    }

    private static final class Model {
        final List<List<String>> rows;
        final int border, header, ink, accent, pad, minimum, maximum, radius, gap;
        final float stroke;
        int[] widths;
        int total;
        float measuredFor=-1;

        Model(List<List<String>> rows,Design d) {
            this.rows=rows;
            border=Themes.mix(d.paper,d.text,.30f);
            header=Themes.mix(d.paper,d.accent,.16f);
            ink=d.text;
            accent=d.accent;
            pad=d.dp(8);
            minimum=d.dp(56);
            radius=d.dp(11);
            gap=d.dp(8);
            maximum=Math.max(d.dp(180),d.context.getResources().getDisplayMetrics().widthPixels-d.dp(48)-2*radius-gap);
            stroke=Math.max(1f,d.dp(1));
        }

        void measure(Paint paint) {
            if (widths!=null && measuredFor==paint.getTextSize()) return;
            measuredFor=paint.getTextSize();
            int columns=rows.get(0).size();
            widths=new int[columns];
            Paint bold=new Paint(paint);
            bold.setTypeface(Typeface.create(paint.getTypeface(),Typeface.BOLD));
            total=0;
            for (int c=0;c<columns;c++) {
                float widest=0;
                for (int r=0;r<rows.size();r++) {
                    List<String> row=rows.get(r);
                    if (c<row.size()) widest=Math.max(widest,(r==0 ? bold : paint).measureText(row.get(c)));
                }
                widths[c]=Math.max(minimum,(int)Math.ceil(widest)+2*pad);
                total+=widths[c];
            }
            if (total>maximum) {
                float scale=(float)maximum/total;
                total=0;
                for (int c=0;c<columns;c++) { widths[c]=Math.max(pad*3,(int)(widths[c]*scale)); total+=widths[c]; }
            }
        }
    }

    static final class TableRowSpan extends ReplacementSpan {
        private final Model model;
        final int row;
        private final boolean last;
        private final Paint fill=new Paint(Paint.ANTI_ALIAS_FLAG), line=new Paint(Paint.ANTI_ALIAS_FLAG), ink=new Paint(Paint.ANTI_ALIAS_FLAG);
        // Where the row was drawn last (layout coordinates), used to turn taps into actions.
        private float drawnX, drawnTop, drawnRowBottom, drawnBottom;
        private boolean drawn;
        private final boolean hasSeparatorBelow;

        TableRowSpan(Model model,int row,boolean last,boolean separatorBelow) { this.model=model; this.row=row; this.last=last; this.hasSeparatorBelow=separatorBelow; }

        private int rowExtra() { return last ? 2*model.radius+2*model.gap : 0; }

        @Override public int getSize(Paint paint,CharSequence text,int start,int end,Paint.FontMetricsInt fm) {
            model.measure(paint);
            if (fm!=null) {
                Paint.FontMetricsInt base=paint.getFontMetricsInt();
                if (row<0) {
                    // The separator row of the Markdown stays in the text but takes almost no room.
                    fm.ascent=fm.top=-1;
                    fm.descent=fm.bottom=0;
                } else {
                    fm.ascent=fm.top=base.ascent-model.pad;
                    fm.descent=fm.bottom=base.descent+model.pad+rowExtra();
                }
            }
            return row<0 ? 1 : model.total+2*model.radius+model.gap;
        }

        @Override public void draw(Canvas canvas,CharSequence text,int start,int end,float x,int top,int y,int bottom,Paint paint) {
            model.measure(paint);
            if (row<0) {
                // The hidden separator line sits between the header and the first row. Paint it as part of the header
                // so there is no gap: same shading, same column lines.
                float right=x+model.total;
                line.setStyle(Paint.Style.STROKE);
                line.setStrokeWidth(model.stroke);
                line.setColor(model.border);
                fill.setStyle(Paint.Style.FILL);
                fill.setColor(model.header);
                canvas.drawRect(x,top,right,bottom,fill);
                float cursor=x;
                for (int c=0;c<model.widths.length;c++) { canvas.drawLine(cursor,top,cursor,bottom,line); cursor+=model.widths[c]; }
                canvas.drawLine(right,top,right,bottom,line);
                canvas.drawLine(x,bottom,right,bottom,line);
                return;
            }
            float rowBottom=bottom-rowExtra();
            drawn=true; drawnX=x; drawnTop=top; drawnRowBottom=rowBottom; drawnBottom=bottom;
            float right=x+model.total;
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(model.stroke);
            line.setColor(model.border);
            fill.setStyle(Paint.Style.FILL);
            if (row==0) { fill.setColor(model.header); canvas.drawRect(x,top,right,rowBottom,fill); canvas.drawLine(x,top,right,top,line); }
            if (row!=0 || !hasSeparatorBelow) canvas.drawLine(x,rowBottom,right,rowBottom,line);
            ink.set(paint);
            ink.setColor(model.ink);
            ink.setTypeface(row==0 ? Typeface.create(paint.getTypeface(),Typeface.BOLD) : paint.getTypeface());
            List<String> cells=model.rows.get(Math.min(row,model.rows.size()-1));
            float cursor=x;
            for (int c=0;c<model.widths.length;c++) {
                canvas.drawLine(cursor,top,cursor,rowBottom,line);
                String cell=c<cells.size() ? cells.get(c) : "";
                CharSequence shown=TextUtils.ellipsize(cell,new android.text.TextPaint(ink),model.widths[c]-2*model.pad,TextUtils.TruncateAt.END);
                canvas.drawText(shown,0,shown.length(),cursor+model.pad,y,ink);
                cursor+=model.widths[c];
            }
            canvas.drawLine(right,top,right,rowBottom,line);
            // + button that adds a column, beside the header row
            if (row==0) plus(canvas,right+model.gap+model.radius,(top+rowBottom)/2f);
            // + button that adds a row, under the last row
            if (last) plus(canvas,x+model.radius+model.gap/2f,rowBottom+model.gap+model.radius);
        }

        private void plus(Canvas canvas,float cx,float cy) {
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(Themes.mix(model.header,model.accent,.35f));
            canvas.drawCircle(cx,cy,model.radius,fill);
            line.setColor(model.accent);
            line.setStrokeCap(Paint.Cap.ROUND);
            line.setStrokeWidth(model.stroke*1.6f);
            float arm=model.radius*.5f;
            canvas.drawLine(cx-arm,cy,cx+arm,cy,line);
            canvas.drawLine(cx,cy-arm,cx,cy+arm,line);
            line.setStrokeCap(Paint.Cap.BUTT);
        }

        /** Classifies a tap given in layout coordinates. */
        int hit(float lx,float ly) {
            if (!drawn || row<0) return HIT_NONE;
            float right=drawnX+model.total, reach=model.radius*1.5f;
            if (row==0 && Math.abs(lx-(right+model.gap+model.radius))<=reach && ly>=drawnTop && ly<=drawnRowBottom) return HIT_ADD_COLUMN;
            if (last && Math.abs(lx-(drawnX+model.radius+model.gap/2f))<=reach && ly>drawnRowBottom && ly<=drawnBottom) return HIT_ADD_ROW;
            if (lx>=drawnX && lx<=right && ly>=drawnTop && ly<=drawnRowBottom) {
                float cursor=drawnX;
                for (int c=0;c<model.widths.length;c++) {
                    cursor+=model.widths[c];
                    if (lx<=cursor) return HIT_CELL+c;
                }
                return HIT_CELL+model.widths.length-1;
            }
            return HIT_NONE;
        }
    }
}
