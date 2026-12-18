package app.polya.notes;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.UUID;

final class VaultItem {
    static final String GENERAL="GENERAL", SOCIAL="SOCIAL", FINANCE="FINANCE", WORK="WORK";
    static final String[] CATEGORIES={GENERAL,SOCIAL,FINANCE,WORK};

    String id=UUID.randomUUID().toString();
    String title="", username="", password="", url="", notes="", category=GENERAL;
    long updatedAt=System.currentTimeMillis();

    JSONObject json() throws JSONException {
        JSONObject row=new JSONObject();
        row.put("id",id); row.put("title",title); row.put("username",username); row.put("password",password);
        row.put("url",url); row.put("notes",notes); row.put("category",category); row.put("updatedAt",updatedAt);
        return row;
    }

    static VaultItem parse(JSONObject row) throws JSONException {
        VaultItem item=new VaultItem();
        item.id=row.getString("id");
        item.title=row.optString("title"); item.username=row.optString("username");
        item.password=row.optString("password"); item.url=row.optString("url");
        item.notes=row.optString("notes");
        String category=row.optString("category",GENERAL);
        item.category=category.length()>64 ? "" : category;
        item.updatedAt=row.optLong("updatedAt",System.currentTimeMillis());
        return item;
    }
}
