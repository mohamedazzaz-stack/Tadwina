package app.polya.notes;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.UUID;

import javax.crypto.AEADBadTagException;

/** Encrypted credential store kept in vault.enc. The derived key lives in memory only while unlocked. */
final class VaultStore {
    private static final int LIMIT=8*1024*1024;
    private final File file, temporary;
    private final Context context;
    private byte[] key, salt;
    final ArrayList<VaultItem> items=new ArrayList<>();
    /** Credential groups: id -> custom name (empty for the built-in names, which are translated). */
    final LinkedHashMap<String,String> groups=new LinkedHashMap<>();

    private static void defaults(LinkedHashMap<String,String> target) {
        for (String id:VaultItem.CATEGORIES) target.put(id,"");
    }

    /** First group id, or "" when every group has been deleted. */
    String firstGroup() { return groups.isEmpty() ? "" : groups.keySet().iterator().next(); }

    String addGroup(String name) {
        String id="G"+UUID.randomUUID().toString().substring(0,12);
        groups.put(id,name);
        return id;
    }

    void renameGroup(String id,String name) { if (groups.containsKey(id)) groups.put(id,name); }

    /**
     * Removes only the group. Its credentials are kept (they stay visible under "All") and no
     * group is ever recreated, so the list may become empty.
     */
    void deleteGroup(String id) {
        groups.remove(id);
        for (VaultItem item:items) if (item.category.equals(id)) item.category="";
    }

    VaultStore(Context context) {
        this.context=context.getApplicationContext();
        file=new File(context.getFilesDir(),"vault.enc");
        temporary=new File(context.getFilesDir(),"vault.enc.tmp");
    }

    boolean exists() { return file.isFile(); }
    boolean unlocked() { return key!=null; }
    byte[] keyCopy() { return key==null ? null : key.clone(); }

    void create(char[] master) throws GeneralSecurityException, IOException {
        lock();
        byte[] newSalt=VaultCrypto.randomBytes(VaultCrypto.SALT);
        key=VaultCrypto.derive(master,newSalt);
        salt=newSalt;
        items.clear();
        groups.clear();
        defaults(groups);
        save();
    }

    boolean unlock(char[] master) throws GeneralSecurityException, IOException {
        byte[] data=read();
        if (!VaultCrypto.valid(data)) throw new IOException("Invalid vault file");
        byte[] fileSalt=VaultCrypto.saltOf(data);
        return adopt(data,fileSalt,VaultCrypto.derive(master,fileSalt));
    }

    boolean unlockWithKey(byte[] candidate) throws GeneralSecurityException, IOException {
        byte[] data=read();
        if (!VaultCrypto.valid(data)) throw new IOException("Invalid vault file");
        return adopt(data,VaultCrypto.saltOf(data),candidate);
    }

    private boolean adopt(byte[] data,byte[] fileSalt,byte[] candidate) throws GeneralSecurityException, IOException {
        byte[] plain=null;
        try {
            plain=VaultCrypto.open(candidate,data);
            ArrayList<VaultItem> parsed=new ArrayList<>();
            LinkedHashMap<String,String> parsedGroups=new LinkedHashMap<>();
            parse(plain,parsed,parsedGroups);
            lock();
            items.addAll(parsed);
            groups.putAll(parsedGroups);
            key=candidate;
            salt=fileSalt;
            return true;
        } catch (AEADBadTagException wrong) {
            VaultCrypto.wipe(candidate);
            return false;
        } catch (JSONException broken) {
            VaultCrypto.wipe(candidate);
            throw new IOException("Vault contents are damaged",broken);
        } finally { VaultCrypto.wipe(plain); }
    }

    private static void parse(byte[] plain,ArrayList<VaultItem> parsed,LinkedHashMap<String,String> parsedGroups) throws JSONException {
        JSONObject root=new JSONObject(new String(plain,StandardCharsets.UTF_8));
        JSONArray groupRows=root.optJSONArray("groups");
        if (groupRows!=null) for (int i=0;i<groupRows.length();i++) {
            JSONObject row=groupRows.getJSONObject(i);
            String id=row.optString("id");
            if (id.isEmpty() || id.length()>64) continue;
            String name=row.optString("name");
            parsedGroups.put(id,name.length()>60 ? name.substring(0,60) : name);
        }
        // Vaults created before groups existed have no "groups" entry; an empty list is a valid, deliberate state.
        if (groupRows==null) defaults(parsedGroups);
        JSONArray rows=root.optJSONArray("items");
        if (rows!=null) for (int i=0;i<rows.length();i++) {
            VaultItem item=VaultItem.parse(rows.getJSONObject(i));
            if (!parsedGroups.containsKey(item.category)) item.category="";
            parsed.add(item);
        }
    }

    void save() throws GeneralSecurityException, IOException {
        if (key==null || salt==null) throw new IOException("Vault is locked");
        byte[] plain=null;
        try {
            JSONArray rows=new JSONArray();
            for (VaultItem item:items) rows.put(item.json());
            JSONObject root=new JSONObject();
            JSONArray groupRows=new JSONArray();
            for (java.util.Map.Entry<String,String> group:groups.entrySet())
                groupRows.put(new JSONObject().put("id",group.getKey()).put("name",group.getValue()));
            root.put("version",1);
            root.put("groups",groupRows);
            root.put("items",rows);
            plain=root.toString().getBytes(StandardCharsets.UTF_8);
            write(VaultCrypto.seal(key,salt,plain));
        } catch (JSONException error) {
            throw new IOException("Could not encode vault",error);
        } finally { VaultCrypto.wipe(plain); }
    }

    /** Re-encrypts the vault under a new master password. Returns false when the current one is wrong. */
    boolean changeMaster(char[] current,char[] replacement) throws GeneralSecurityException, IOException {
        if (key==null) return false;
        byte[] check=VaultCrypto.derive(current,salt);
        boolean same=MessageDigest.isEqual(check,key);
        VaultCrypto.wipe(check);
        if (!same) return false;
        byte[] newSalt=VaultCrypto.randomBytes(VaultCrypto.SALT);
        byte[] newKey=VaultCrypto.derive(replacement,newSalt);
        VaultCrypto.wipe(key);
        key=newKey;
        salt=newSalt;
        save();
        return true;
    }

    void lock() {
        VaultCrypto.wipe(key);
        key=null;
        salt=null;
        items.clear();
        groups.clear();
    }

    void exportTo(OutputStream out) throws IOException {
        out.write(read());
        out.flush();
    }

    /** Replaces the vault with an exported file. The vault stays locked afterwards. */
    void importFrom(InputStream in) throws IOException {
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        byte[] buffer=new byte[8192];
        int total=0;
        for (int read; (read=in.read(buffer))!=-1;) {
            total+=read;
            if (total>LIMIT) throw new IOException("Vault file too large");
            bytes.write(buffer,0,read);
        }
        byte[] data=bytes.toByteArray();
        if (!VaultCrypto.valid(data)) throw new IOException("Invalid vault file");
        lock();
        write(data);
    }

    private byte[] read() throws IOException {
        if (!file.isFile() || file.length()>LIMIT) throw new IOException("Vault file unavailable");
        try (InputStream in=new FileInputStream(file)) {
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            byte[] buffer=new byte[8192];
            for (int read; (read=in.read(buffer))!=-1;) bytes.write(buffer,0,read);
            return bytes.toByteArray();
        }
    }

    private void write(byte[] data) throws IOException {
        try (FileOutputStream out=new FileOutputStream(temporary)) {
            out.write(data);
            out.getFD().sync();
        }
        if (!temporary.renameTo(file)) {
            file.delete();
            if (!temporary.renameTo(file)) throw new IOException("Could not save vault");
        }
        NotesStore.bumpRevision(context);
    }
}
