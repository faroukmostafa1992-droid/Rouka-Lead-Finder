package com.roukaprinting.leadfinder;

import android.app.*;
import android.os.Bundle;
import android.content.*;
import android.net.Uri;
import android.view.*;
import android.widget.*;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

public class MainActivity extends Activity {
    EditText sourceUrl, comments;
    TextView stats, leadsView;
    ArrayList<Lead> leads = new ArrayList<>();
    LeadsDb db;
    static final int PICK_TEXT = 10, SAVE_CSV = 11;

    static class Lead {
        String name, phone, company, activity, reason, comment, source;
        Lead(String n,String p,String c,String a,String r,String cm,String s) {
            name=n; phone=p; company=c; activity=a; reason=r; comment=cm; source=s;
        }
    }

    static class LeadsDb extends SQLiteOpenHelper {
        LeadsDb(Context c) { super(c, "rouka_leads.db", null, 1); }
        public void onCreate(SQLiteDatabase d) {
            d.execSQL("CREATE TABLE leads (id INTEGER PRIMARY KEY AUTOINCREMENT, phone TEXT UNIQUE, name TEXT, company TEXT, activity TEXT, reason TEXT, comment TEXT, source TEXT)");
        }
        public void onUpgrade(SQLiteDatabase d,int oldV,int newV) { }
        boolean add(Lead l) {
            android.content.ContentValues v = new android.content.ContentValues();
            v.put("phone",l.phone); v.put("name",l.name); v.put("company",l.company);
            v.put("activity",l.activity); v.put("reason",l.reason); v.put("comment",l.comment); v.put("source",l.source);
            return getWritableDatabase().insertWithOnConflict("leads",null,v,SQLiteDatabase.CONFLICT_IGNORE) != -1;
        }
        ArrayList<Lead> all() {
            ArrayList<Lead> a = new ArrayList<>();
            try(Cursor c=getReadableDatabase().rawQuery("SELECT name,phone,company,activity,reason,comment,source FROM leads ORDER BY id DESC",null)) {
                while(c.moveToNext()) a.add(new Lead(c.getString(0),c.getString(1),c.getString(2),c.getString(3),c.getString(4),c.getString(5),c.getString(6)));
            }
            return a;
        }
    }

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        db = new LeadsDb(this);
        leads = db.all();
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(1); page.setPadding(28,24,28,24);
        page.setBackgroundColor(0xFFFFFAF5);
        ScrollView scroll = new ScrollView(this);
        LinearLayout content = new LinearLayout(this); content.setOrientation(1);
        scroll.addView(content);
        TextView title = new TextView(this); title.setText("Rouka Lead Finder");
        title.setTextSize(26); title.setTextColor(0xFF7A2947); title.setPadding(0,0,0,8);
        content.addView(title);
        TextView sub = new TextView(this); sub.setText("اكتشاف عملاء محتملين للمطبعة من التعليقات المتاحة");
        sub.setTextSize(14); content.addView(sub);
        sourceUrl = new EditText(this); sourceUrl.setHint("رابط بوست Facebook (للتوثيق)"); content.addView(sourceUrl);
        comments = new EditText(this); comments.setHint("الصق التعليقات هنا، كل تعليق في سطر"); comments.setMinLines(6);
        comments.setGravity(Gravity.TOP); content.addView(comments);
        addButton(content,"تحليل التعليقات",v -> analyze(comments.getText().toString()));
        addButton(content,"استيراد ملف TXT / CSV",v -> pickFile());
        stats = new TextView(this); stats.setText("العملاء: 0"); stats.setTextSize(16); stats.setPadding(0,18,0,8); content.addView(stats);
        leadsView = new TextView(this); leadsView.setTextSize(13); content.addView(leadsView);
        addButton(content,"تصدير العملاء إلى CSV (يفتح في Excel)",v -> exportCsv());
        TextView note = new TextView(this);
        note.setText("\nملاحظة: إدخال رابط البوست لا يمنح التطبيق صلاحية قراءة Facebook تلقائياً. استورد التعليقات التي يمكنك الوصول إليها قانونياً عن طريق اللصق أو ملف.");
        note.setTextSize(12); note.setTextColor(0xFF666666); content.addView(note);
        page.addView(scroll); setContentView(page);
        render();
    }

    void addButton(LinearLayout parent,String label, View.OnClickListener action) {
        Button b = new Button(this); b.setText(label); b.setOnClickListener(action); parent.addView(b);
    }

    void pickFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.setType("*/*"); i.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(i,PICK_TEXT);
    }

    @Override protected void onActivityResult(int req,int res,Intent data) {
        super.onActivityResult(req,res,data);
        if(res!=RESULT_OK || data==null || data.getData()==null) return;
        Uri uri=data.getData();
        if(req==PICK_TEXT) {
            try(InputStream in=getContentResolver().openInputStream(uri)) {
                ByteArrayOutputStream out=new ByteArrayOutputStream(); byte[] buf=new byte[4096]; int n;
                while((n=in.read(buf))>0) out.write(buf,0,n);
                comments.setText(new String(out.toByteArray(), StandardCharsets.UTF_8));
                Toast.makeText(this,"تم استيراد الملف. اضغط تحليل التعليقات.",Toast.LENGTH_LONG).show();
            } catch(Exception e){ toast("تعذر قراءة الملف"); }
        } else if(req==SAVE_CSV) {
            try(OutputStream out=getContentResolver().openOutputStream(uri)) {
                out.write(toCsv().getBytes(StandardCharsets.UTF_8)); toast("تم تصدير الملف");
            } catch(Exception e){ toast("فشل التصدير"); }
        }
    }

    void analyze(String raw) {
        if(raw.trim().isEmpty()){toast("الصق التعليقات أولاً");return;}
        String src=sourceUrl.getText().toString().trim();
        String[] lines=raw.split("\\r?\\n");
        int added=0;
        for(String line:lines) {
            String s=toWesternDigits(line.trim()); if(s.isEmpty()) continue;
            Matcher m=Pattern.compile("(?:\\+?20|0020|0)?1[0125][0-9]{8}").matcher(s);
            String rawPhone=m.find()?m.group():"";
            String phone=rawPhone.isEmpty()?"":normalize(rawPhone);
            if(phone.length()!=11 || !phone.startsWith("01")) continue;
            String name=guessName(s,rawPhone);
            String reason=classify(s);
            String activity=classifyActivity(s);
            String company=guessCompany(s);
            Lead lead = new Lead(name,phone,company,activity,reason,s,src);
            if(db.add(lead)){leads.add(0,lead);added++;}
        }
        render();
        toast("تم العثور على "+added+" عميل جديد");
    }

    String toWesternDigits(String input) {
        StringBuilder b = new StringBuilder();
        for (int i=0;i<input.length();i++) {
            char c=input.charAt(i);
            if (c>='٠' && c<='٩') c=(char)('0'+(c-'٠'));
            else if (c>='۰' && c<='۹') c=(char)('0'+(c-'۰'));
            b.append(c);
        }
        return b.toString();
    }
    String normalize(String p) {
        String d=p.replaceAll("[^0-9]","");
        if(d.startsWith("0020")) d=d.substring(4);
        else if(d.startsWith("20") && d.length()==12) d=d.substring(2);
        if(d.length()==11 && d.startsWith("0")) return d;
        if(d.length()==10 && d.startsWith("1")) return "0"+d;
        return d;
    }
    String guessName(String s,String phone) {
        String x=s.replace(phone,"").replaceAll("[^\\p{L} ]"," ").trim().replaceAll("\\s+"," ");
        String[] words=x.split(" ");
        if(words.length==0 || x.length()<2) return "غير محدد";
        StringBuilder b=new StringBuilder();
        for(int i=0;i<Math.min(words.length,3);i++){if(words[i].length()>1){if(b.length()>0)b.append(" ");b.append(words[i]);}}
        return b.length()==0?"غير محدد":b.toString();
    }
    String classify(String s) {
        String x=s.toLowerCase(Locale.ROOT);
        if(has(x,"سعر","الاسعار","بكام","price","عرض")) return "استفسار عن السعر";
        if(has(x,"محتاج","عايز","عاوز","مطلوب","نحتاج","طلب")) return "طلب خدمة / عرض سعر";
        if(has(x,"مصنع","شركة","توريد","مورد","تصنيع")) return "احتياج تجاري / توريد";
        if(has(x,"رقم","اتصل","كلمني","واتساب","تواصل")) return "طلب تواصل";
        return "سبب غير واضح - مراجعة يدوية";
    }
    String classifyActivity(String s) {
        String x=s.toLowerCase(Locale.ROOT);
        if(has(x,"ملابس","تيشيرت","تي شيرت","يونيفورم","نسيج","قماش")) return "ملابس / مصانع ملابس";
        if(has(x,"سيلك","سكرين","طباعة","طباعه")) return "طباعة";
        if(has(x,"مصنع","تصنيع","ورشة","ورش")) return "مصنع / ورشة";
        if(has(x,"جملة","تاجر","محل")) return "تجارة";
        return "نشاط غير محدد";
    }
    String guessCompany(String s) {
        String[] markers={"مصنع","شركة","مؤسسة","ورشة"};
        for(String k:markers){int i=s.indexOf(k); if(i>=0){int end=Math.min(s.length(),i+45); return s.substring(i,end).trim();}}
        return "غير محدد";
    }
    boolean has(String s,String... keys){for(String k:keys)if(s.contains(k))return true;return false;}
    void render() {
        stats.setText("إجمالي العملاء المحفوظين على الجهاز: "+leads.size());
        StringBuilder b=new StringBuilder();
        for(int i=0;i<leads.size();i++){
            Lead l=leads.get(i);
            b.append("\\n").append(i+1).append(") ").append(l.name).append("\\n📞 ").append(l.phone)
             .append("\\nالنشاط: ").append(l.activity).append("\\nالسبب: ").append(l.reason)
             .append("\\nالشركة: ").append(l.company).append("\\nالتعليق: ").append(l.comment).append("\\n");
        }
        leadsView.setText(b.toString());
    }
    String esc(String x){return "\""+(x==null?"":x.replace("\"","\\""))+"\"";}
    String toCsv(){
        StringBuilder b=new StringBuilder("\uFEFFالاسم,الهاتف,الشركة,النشاط,سبب الاهتمام,التعليق,رابط المصدر\\n");
        for(Lead l:leads)b.append(esc(l.name)).append(",").append(esc(l.phone)).append(",").append(esc(l.company)).append(",")
            .append(esc(l.activity)).append(",").append(esc(l.reason)).append(",").append(esc(l.comment)).append(",").append(esc(l.source)).append("\\n");
        return b.toString();
    }
    void exportCsv(){
        if(leads.isEmpty()){toast("لا توجد بيانات للتصدير");return;}
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT); i.setType("text/csv");
        i.putExtra(Intent.EXTRA_TITLE,"Rouka_Leads.csv"); i.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(i,SAVE_CSV);
    }
    void toast(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
}