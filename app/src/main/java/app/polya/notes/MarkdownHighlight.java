package app.polya.notes;

import android.graphics.Typeface;
import android.text.Spannable;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.text.style.UnderlineSpan;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Live styling for Markdown mode. The text stays plain Markdown; these spans are only decoration,
 * they are never stored, so switching modes cannot lose content.
 */
final class MarkdownHighlight {
    private MarkdownHighlight() {}

    interface Md {}
    static final class Bold extends StyleSpan implements Md { Bold() { super(Typeface.BOLD); } }
    static final class Italic extends StyleSpan implements Md { Italic() { super(Typeface.ITALIC); } }
    static final class Size extends RelativeSizeSpan implements Md { Size(float size) { super(size); } }
    static final class Ink extends ForegroundColorSpan implements Md { Ink(int color) { super(color); } }
    static final class Back extends BackgroundColorSpan implements Md { Back(int color) { super(color); } }
    static final class Mono extends TypefaceSpan implements Md { Mono() { super("monospace"); } }
    static final class Strike extends StrikethroughSpan implements Md {}
    static final class Under extends UnderlineSpan implements Md {}

    private static final Pattern HEADING=Pattern.compile("^(#{1,6})[ \\t]+");
    private static final Pattern LIST=Pattern.compile("^\\s*([-*+]|\\d+[.)])\\s+(\\[[ xX]\\]\\s+)?");
    private static final Pattern RULE=Pattern.compile("^\\s{0,3}([-*_])(?:\\s*\\1){2,}\\s*$");
    private static final Pattern FENCE=Pattern.compile("^\\s{0,3}(`{3,}|~{3,})");
    private static final Pattern BOLD=Pattern.compile("(\\*\\*|__)(?=\\S)(.+?)(?<=\\S)\\1");
    private static final Pattern ITALIC=Pattern.compile("(?<![*\\w])([*_])(?![*\\s_])(.+?)(?<![*\\s_])\\1(?![*\\w])");
    private static final Pattern STRIKE=Pattern.compile("(~~)(?=\\S)(.+?)(?<=\\S)\\1");
    private static final Pattern CODE=Pattern.compile("(`+)(.+?)\\1");
    private static final Pattern LINK=Pattern.compile("(!?\\[)([^\\]\\n]*)(\\]\\()([^)\\n]*)(\\))");

    private static final float[] HEADING_SIZE={1.55f,1.38f,1.22f,1.12f,1.05f,1f};

    static Spannable highlight(String body,Design d) {
        android.text.SpannableStringBuilder text=new android.text.SpannableStringBuilder(body);
        apply(text,d,0,text.length());
        return text;
    }

    private static int lineStart(CharSequence text,int at) {
        int i=Math.min(at,text.length());
        while (i>0 && text.charAt(i-1)!='\n') i--;
        return i;
    }

    private static int lineEnd(CharSequence text,int at) {
        int i=Math.max(0,at);
        while (i<text.length() && text.charAt(i)!='\n') i++;
        return i;
    }

    static void apply(Spannable text,Design d,int start,int end) {
        int from=lineStart(text,Math.max(0,Math.min(start,text.length())));
        int to=lineEnd(text,Math.max(0,Math.min(Math.max(start,end),text.length())));
        for (Md old:text.getSpans(from,to,Md.class)) text.removeSpan(old);
        for (RichText.Divider old:text.getSpans(from,to,RichText.Divider.class)) text.removeSpan(old);
        // Are we inside a fenced block when this range starts?
        boolean fenced=false;
        for (int pos=0;pos<from;) {
            int stop=lineEnd(text,pos);
            if (isFence(text,pos,stop)) fenced=!fenced;
            pos=stop+1;
        }
        int dim=d.muted, accent=d.accent, codeFill=Themes.mix(d.paper,d.text,.09f);
        for (int pos=from;pos<=to;) {
            int stop=Math.min(lineEnd(text,pos),to);
            int length=stop-pos;
            if (length>0 && length<=4000) {
                CharSequence line=text.subSequence(pos,stop);
                if (isFence(text,pos,stop)) {
                    fenced=!fenced;
                    mark(text,new Mono(),pos,stop);
                    mark(text,new Ink(dim),pos,stop);
                } else if (fenced) {
                    mark(text,new Mono(),pos,stop);
                    mark(text,new Back(codeFill),pos,stop);
                } else {
                    styleLine(text,d,line,pos,stop,dim,accent,codeFill);
                }
            }
            pos=stop+1;
        }
        NoteTable.decorate(text,d,from,to);
    }

    private static boolean isFence(CharSequence text,int start,int end) {
        return end-start>=3 && FENCE.matcher(text.subSequence(start,end)).find();
    }

    private static void mark(Spannable text,Object span,int start,int end) {
        if (end>start) text.setSpan(span,start,end,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private static void styleLine(Spannable text,Design d,CharSequence line,int pos,int stop,int dim,int accent,int codeFill) {
        Matcher rule=RULE.matcher(line);
        if (rule.find()) { text.setSpan(new RichText.Divider(Themes.mix(d.paper,d.text,.35f),d.dp(1)),pos,stop,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE); return; }
        Matcher heading=HEADING.matcher(line);
        int contentStart=pos;
        if (heading.find()) {
            int level=heading.group(1).length();
            mark(text,new Size(HEADING_SIZE[level-1]),pos,stop);
            mark(text,new Bold(),pos,stop);
            mark(text,new Ink(accent),pos,pos+heading.end());
            contentStart=pos+heading.end();
        } else if (line.length()>0 && line.charAt(0)=='>') {
            mark(text,new Ink(dim),pos,stop);
            mark(text,new Italic(),pos,stop);
            mark(text,new Ink(accent),pos,pos+1);
        } else {
            Matcher list=LIST.matcher(line);
            if (list.find()) { mark(text,new Ink(accent),pos,pos+list.end()); contentStart=pos+list.end(); }
        }
        inline(text,line.toString(),pos,contentStart-pos,dim,codeFill,d);
    }

    private static void inline(Spannable text,String line,int pos,int skip,int dim,int codeFill,Design d) {
        Matcher code=CODE.matcher(line);
        while (code.find()) {
            if (code.start()<skip) continue;
            mark(text,new Mono(),pos+code.start(),pos+code.end());
            mark(text,new Back(codeFill),pos+code.start(),pos+code.end());
            mark(text,new Ink(dim),pos+code.start(),pos+code.start(1)+code.group(1).length());
            mark(text,new Ink(dim),pos+code.end()-code.group(1).length(),pos+code.end());
        }
        wrap(text,BOLD,line,pos,skip,new Bold(),dim);
        wrap(text,ITALIC,line,pos,skip,new Italic(),dim);
        wrap(text,STRIKE,line,pos,skip,new Strike(),dim);
        Matcher link=LINK.matcher(line);
        while (link.find()) {
            if (link.start()<skip) continue;
            mark(text,new Ink(d.accent),pos+link.start(2),pos+link.end(2));
            mark(text,new Under(),pos+link.start(2),pos+link.end(2));
            mark(text,new Ink(dim),pos+link.start(1),pos+link.end(1));
            mark(text,new Ink(dim),pos+link.start(3),pos+link.end(5));
        }
    }

    private static void wrap(Spannable text,Pattern pattern,String line,int pos,int skip,Object style,int dim) {
        Matcher matcher=pattern.matcher(line);
        while (matcher.find()) {
            if (matcher.start()<skip) continue;
            int marker=matcher.group(1).length();
            Object copy=style instanceof Bold ? new Bold() : style instanceof Italic ? new Italic() : new Strike();
            mark(text,copy,pos+matcher.start()+marker,pos+matcher.end()-marker);
            mark(text,new Ink(dim),pos+matcher.start(),pos+matcher.start()+marker);
            mark(text,new Ink(dim),pos+matcher.end()-marker,pos+matcher.end());
        }
    }
}
