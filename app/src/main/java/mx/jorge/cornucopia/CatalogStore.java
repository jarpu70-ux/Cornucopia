package mx.jorge.cornucopia;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Catálogo persistente local que sustituye a COD.xlsx. */
public final class CatalogStore {
    private static final String PREFS = "cod_catalog_v1";
    private static final String KEY_T1 = "t1_items";
    private static final String KEY_T13 = "t13_items";
    private static final String KEY_T12 = "t12_items";
    private static final String KEY_T3 = "t3_items";
    private static final String KEY_T2 = "t2_items";
    private static final String KEY_SCANNED = "scanned_items";
    private static final String KEY_TRASH = "trash_items";

    private final SharedPreferences prefs;

    public CatalogStore(Context context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!prefs.contains(KEY_T1)) writeT1(defaultT1Items());
        if (!prefs.contains(KEY_T13)) prefs.edit().putString(KEY_T13, "[]").apply(); // sin productos de fábrica
        if (!prefs.contains(KEY_T12)) writeT12(defaultT12Items());
        if (!prefs.contains(KEY_T2)) writeT2(defaultT2Items());
        if (!prefs.contains(KEY_T3)) prefs.edit().putString(KEY_T3, "[]").apply(); // sin productos de fábrica
        if (!prefs.contains(KEY_SCANNED)) prefs.edit().putString(KEY_SCANNED, "[]").apply();
        if (!prefs.contains(KEY_TRASH)) prefs.edit().putString(KEY_TRASH, "[]").apply();
    }

    public List<T1Item> getT1() {
        List<T1Item> result = new ArrayList<>();
        // Tolerante: un producto dañado se salta; nunca se borra la lista entera.
        for (JSONObject item : readArray(KEY_T1)) {
            result.add(new T1Item(idOf(item, "t1"), item.optString("name", ""),
                    item.optString("code", ""), item.optString("price", ""), item.optString("weight", "")));
        }
        return result;
    }

    public List<T2Item> getT2() {
        List<T2Item> result = new ArrayList<>();
        for (JSONObject item : readArray(KEY_T2)) {
            result.add(new T2Item(idOf(item, "t2"), item.optString("name", ""),
                    item.optString("quantity", ""), item.optString("unitPrice", ""),
                    item.optString("productCode", "")));
        }
        return result;
    }

    public List<T12Item> getT12() {
        List<T12Item> result = new ArrayList<>();
        for (JSONObject item : readArray(KEY_T12)) {
            result.add(new T12Item(idOf(item, "t12"), item.optString("name", ""),
                    item.optString("first", ""), item.optString("second", ""), item.optString("third", ""),
                    item.optString("measure", ""), item.optString("suffix", "")));
        }
        return result;
    }

    /**
     * Lee una lista guardada. Si el texto completo está dañado (no es JSON), se guarda una
     * copia en "&lt;clave&gt;_danado" antes de seguir con la lista vacía, para no perder nada.
     */
    private List<JSONObject> readArray(String key) {
        List<JSONObject> out = new ArrayList<>();
        String raw = prefs.getString(key, "[]");
        JSONArray array;
        try {
            array = new JSONArray(raw == null ? "[]" : raw);
        } catch (Exception error) {
            prefs.edit().putString(key + "_danado", raw).apply();
            return out;
        }
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item != null) out.add(item);
        }
        return out;
    }

    private String idOf(JSONObject item, String prefix) {
        String id = item.optString("id", "");
        return id.isEmpty() ? prefix + "-" + Integer.toHexString(item.toString().hashCode()) : id;
    }

    public List<T3Item> getT3() {
        List<T3Item> result = new ArrayList<>();
        for (JSONObject item : readArray(KEY_T3)) {
            // Los T3 de la 1.14 guardaban "first"/"second": se conserva el código.
            String code = item.optString("code", item.optString("first", ""));
            result.add(new T3Item(idOf(item, "t3"), item.optString("name", ""), code,
                    item.optString("price", ""), item.optString("weight", "")));
        }
        return result;
    }

    public void saveT3(T3Item value) {
        List<T3Item> items = getT3();
        boolean replaced = false;
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).id.equals(value.id)) {
                items.set(i, value);
                replaced = true;
                break;
            }
        }
        if (!replaced) items.add(value);
        writeT3(items);
    }

    public void moveT3ToTrash(String id) {
        List<T3Item> items = getT3();
        for (int i = 0; i < items.size(); i++) {
            T3Item item = items.get(i);
            if (!item.id.equals(id)) continue;
            JSONObject data = new JSONObject();
            try {
                data.put("code", item.code).put("price", item.price).put("weight", item.weight);
            } catch (Exception ignored) {}
            addTrash(new TrashItem(newId("trash"), "T3", item.id, item.name, data));
            items.remove(i);
            writeT3(items);
            return;
        }
    }

    public void reorderT3(List<String> ids) {
        List<T3Item> items = getT3();
        List<T3Item> ordered = new ArrayList<>();
        for (String id : ids) for (T3Item item : items) {
            if (item.id.equals(id) && !ordered.contains(item)) ordered.add(item);
        }
        for (T3Item item : items) if (!ordered.contains(item)) ordered.add(item);
        writeT3(ordered);
    }

    private void writeT3(List<T3Item> items) {
        JSONArray array = new JSONArray();
        for (T3Item item : items) {
            JSONObject json = new JSONObject();
            try {
                json.put("id", item.id).put("name", item.name).put("code", item.code)
                        .put("price", item.price).put("weight", item.weight);
            } catch (Exception ignored) {}
            array.put(json);
        }
        prefs.edit().putString(KEY_T3, array.toString()).apply();
    }

    public void saveT1(T1Item value) {
        List<T1Item> items = getT1();
        boolean replaced = false;
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).id.equals(value.id)) {
                items.set(i, value);
                replaced = true;
                break;
            }
        }
        if (!replaced) items.add(value);
        writeT1(items);
    }

    public void saveT2(T2Item value) {
        List<T2Item> items = getT2();
        boolean replaced = false;
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).id.equals(value.id)) {
                items.set(i, value);
                replaced = true;
                break;
            }
        }
        if (!replaced) items.add(value);
        writeT2(items);
    }

    public void saveT12(T12Item value) {
        List<T12Item> items = getT12();
        boolean replaced = false;
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).id.equals(value.id)) {
                items.set(i, value);
                replaced = true;
                break;
            }
        }
        if (!replaced) items.add(value);
        writeT12(items);
    }

    public List<ScannedItem> getScanned() {
        List<ScannedItem> result = new ArrayList<>();
        for (JSONObject item : readArray(KEY_SCANNED)) {
            String payload = item.optString("payload", "");
            if (payload.isEmpty()) continue;
            result.add(new ScannedItem(idOf(item, "scan"), item.optString("name", ""),
                    payload, item.optString("kind", "CODE128"), item.optString("weight", ""),
                    item.optString("price", "")));
        }
        return result;
    }

    public void saveScanned(ScannedItem value) {
        List<ScannedItem> items = getScanned();
        boolean replaced = false;
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).id.equals(value.id)) {
                items.set(i, value);
                replaced = true;
                break;
            }
        }
        if (!replaced) items.add(value);
        writeScanned(items);
    }

    public ScannedItem findScanned(String id) {
        for (ScannedItem item : getScanned()) {
            if (item.id.equals(id)) return item;
        }
        return null;
    }

    public ScannedItem findScannedByPayload(String payload) {
        if (payload == null) return null;
        for (ScannedItem item : getScanned()) {
            if (payload.equals(item.payload)) return item;
        }
        return null;
    }

    public void deleteScanned(String id) {
        if (id == null) return;
        List<ScannedItem> items = getScanned();
        for (int i = items.size() - 1; i >= 0; i--) {
            if (id.equals(items.get(i).id)) items.remove(i);
        }
        writeScanned(items);
    }

    public List<TrashItem> getTrash() {
        List<TrashItem> result = new ArrayList<>();
        for (JSONObject item : readArray(KEY_TRASH)) {
            String trashId = item.optString("trashId", "");
            String section = item.optString("section", "");
            if (trashId.isEmpty() || section.isEmpty()) continue;
            JSONObject data = item.optJSONObject("data");
            result.add(new TrashItem(trashId, section, item.optString("productId", ""),
                    item.optString("name", ""), data == null ? new JSONObject() : data));
        }
        return result;
    }

    // ---------------------------------------------------------------- T1.3 (mismos campos que T1)

    public List<T1Item> getT13() {
        List<T1Item> result = new ArrayList<>();
        for (JSONObject item : readArray(KEY_T13)) {
            result.add(new T1Item(idOf(item, "t13"), item.optString("name", ""),
                    item.optString("code", ""), item.optString("price", ""), item.optString("weight", "")));
        }
        return result;
    }

    public void saveT13(T1Item value) {
        List<T1Item> items = getT13();
        boolean replaced = false;
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).id.equals(value.id)) {
                items.set(i, value);
                replaced = true;
                break;
            }
        }
        if (!replaced) items.add(value);
        writeT13(items);
    }

    public void moveT13ToTrash(String id) {
        List<T1Item> items = getT13();
        for (int i = 0; i < items.size(); i++) {
            T1Item item = items.get(i);
            if (!item.id.equals(id)) continue;
            JSONObject data = new JSONObject();
            try {
                data.put("code", item.code).put("price", item.price).put("weight", item.weight);
            } catch (Exception ignored) {}
            addTrash(new TrashItem(newId("trash"), "T1.3", item.id, item.name, data));
            items.remove(i);
            writeT13(items);
            return;
        }
    }

    public void reorderT13(List<String> ids) {
        writeT13(orderT1(getT13(), ids));
    }

    private void writeT13(List<T1Item> items) {
        JSONArray array = new JSONArray();
        for (T1Item item : items) {
            JSONObject json = new JSONObject();
            try {
                json.put("id", item.id).put("name", item.name).put("code", item.code)
                        .put("price", item.price).put("weight", item.weight);
            } catch (Exception ignored) {}
            array.put(json);
        }
        prefs.edit().putString(KEY_T13, array.toString()).apply();
    }

    public void moveT1ToTrash(String id) {
        List<T1Item> items = getT1();
        for (int i = 0; i < items.size(); i++) {
            T1Item item = items.get(i);
            if (!item.id.equals(id)) continue;
            JSONObject data = new JSONObject();
            try {
                data.put("code", item.code).put("price", item.price).put("weight", item.weight);
            } catch (Exception ignored) {}
            addTrash(new TrashItem(newId("trash"), "T1", item.id, item.name, data));
            items.remove(i);
            writeT1(items);
            return;
        }
    }

    public void moveT12ToTrash(String id) {
        List<T12Item> items = getT12();
        for (int i = 0; i < items.size(); i++) {
            T12Item item = items.get(i);
            if (!item.id.equals(id)) continue;
            JSONObject data = new JSONObject();
            try {
                data.put("first", item.first).put("second", item.second)
                        .put("third", item.third).put("measure", item.measure)
                        .put("suffix", item.suffix);
            } catch (Exception ignored) {}
            addTrash(new TrashItem(newId("trash"), "T1.2", item.id, item.name, data));
            items.remove(i);
            writeT12(items);
            return;
        }
    }

    public void moveT2ToTrash(String id) {
        List<T2Item> items = getT2();
        for (int i = 0; i < items.size(); i++) {
            T2Item item = items.get(i);
            if (!item.id.equals(id)) continue;
            JSONObject data = new JSONObject();
            try {
                data.put("quantity", item.quantity).put("unitPrice", item.unitPrice)
                        .put("productCode", item.productCode);
            } catch (Exception ignored) {}
            addTrash(new TrashItem(newId("trash"), "T2", item.id, item.name, data));
            items.remove(i);
            writeT2(items);
            return;
        }
    }

    public void moveScannedToTrash(String id) {
        List<ScannedItem> items = getScanned();
        for (int i = 0; i < items.size(); i++) {
            ScannedItem item = items.get(i);
            if (!item.id.equals(id)) continue;
            JSONObject data = new JSONObject();
            try {
                data.put("payload", item.payload).put("kind", item.kind).put("weight", item.weight)
                        .put("price", item.price);
            } catch (Exception ignored) {}
            addTrash(new TrashItem(newId("trash"), "CATÁLOGO", item.id, item.name, data));
            items.remove(i);
            writeScanned(items);
            return;
        }
    }

    public void restoreTrash(String trashId) {
        List<TrashItem> items = getTrash();
        for (int i = 0; i < items.size(); i++) {
            TrashItem item = items.get(i);
            if (!item.trashId.equals(trashId)) continue;
            if ("T1".equals(item.section)) {
                List<T1Item> restored = getT1();
                removeT1(restored, item.productId);
                restored.add(new T1Item(item.productId, item.name, item.data.optString("code", ""),
                        item.data.optString("price", ""), item.data.optString("weight", "")));
                writeT1(restored);
            } else if ("T1.3".equals(item.section)) {
                List<T1Item> restored = getT13();
                removeT1(restored, item.productId);
                restored.add(new T1Item(item.productId, item.name, item.data.optString("code", ""),
                        item.data.optString("price", ""), item.data.optString("weight", "")));
                writeT13(restored);
            } else if ("T1.2".equals(item.section)) {
                List<T12Item> restored = getT12();
                removeT12(restored, item.productId);
                restored.add(new T12Item(item.productId, item.name,
                        item.data.optString("first", ""), item.data.optString("second", ""),
                        item.data.optString("third", ""), item.data.optString("measure", ""),
                        item.data.optString("suffix", "")));
                writeT12(restored);
            } else if ("T2".equals(item.section)) {
                List<T2Item> restored = getT2();
                removeT2(restored, item.productId);
                restored.add(new T2Item(item.productId, item.name, item.data.optString("quantity", ""),
                        item.data.optString("unitPrice", ""), item.data.optString("productCode", "")));
                writeT2(restored);
            } else if ("T3".equals(item.section)) {
                List<T3Item> restored = getT3();
                for (int k = restored.size() - 1; k >= 0; k--) {
                    if (restored.get(k).id.equals(item.productId)) restored.remove(k);
                }
                restored.add(new T3Item(item.productId, item.name,
                        item.data.optString("code", item.data.optString("first", "")),
                        item.data.optString("price", ""), item.data.optString("weight", "")));
                writeT3(restored);
            } else if ("CATÁLOGO".equals(item.section)) {
                List<ScannedItem> restored = getScanned();
                removeScanned(restored, item.productId);
                restored.add(new ScannedItem(item.productId, item.name, item.data.optString("payload", ""),
                        item.data.optString("kind", ""), item.data.optString("weight", ""),
                        item.data.optString("price", "")));
                writeScanned(restored);
            }
            items.remove(i);
            writeTrash(items);
            return;
        }
    }

    public void deleteTrashForever(String trashId) {
        List<TrashItem> items = getTrash();
        for (int i = items.size() - 1; i >= 0; i--) {
            if (items.get(i).trashId.equals(trashId)) items.remove(i);
        }
        writeTrash(items);
    }

    private void addTrash(TrashItem item) {
        List<TrashItem> items = getTrash();
        items.add(item);
        writeTrash(items);
    }

    private static void removeT1(List<T1Item> items, String id) {
        for (int i = items.size() - 1; i >= 0; i--) if (items.get(i).id.equals(id)) items.remove(i);
    }

    private static void removeT2(List<T2Item> items, String id) {
        for (int i = items.size() - 1; i >= 0; i--) if (items.get(i).id.equals(id)) items.remove(i);
    }

    private static void removeT12(List<T12Item> items, String id) {
        for (int i = items.size() - 1; i >= 0; i--) if (items.get(i).id.equals(id)) items.remove(i);
    }

    private static void removeScanned(List<ScannedItem> items, String id) {
        for (int i = items.size() - 1; i >= 0; i--) if (items.get(i).id.equals(id)) items.remove(i);
    }

    public void reorderT1(List<String> ids) {
        writeT1(orderT1(getT1(), ids));
    }

    public void reorderT2(List<String> ids) {
        writeT2(orderT2(getT2(), ids));
    }

    public void reorderT12(List<String> ids) {
        writeT12(orderT12(getT12(), ids));
    }

    public String newId(String prefix) {
        return prefix + "-" + System.currentTimeMillis();
    }

    public T1Item getOriginalT1(String id) {
        for (T1Item item : defaultT1Items()) {
            if (item.id.equals(id)) return item;
        }
        return null;
    }

    public T2Item getOriginalT2(String id) {
        for (T2Item item : defaultT2Items()) {
            if (item.id.equals(id)) return item;
        }
        return null;
    }

    public T12Item getOriginalT12(String id) {
        for (T12Item item : defaultT12Items()) {
            if (item.id.equals(id)) return item;
        }
        return null;
    }

    public void resetDefaults() {
        writeT1(defaultT1Items());
        writeT12(defaultT12Items());
        writeT2(defaultT2Items());
    }

    private static List<T1Item> defaultT1Items() {
        List<T1Item> t1 = new ArrayList<>();
        t1.add(new T1Item("t1-1", "PYMAM", "2503538", "003200", "01025"));
        t1.add(new T1Item("t1-2", "CCHBCO", "2503659", "016300", "00272"));
        t1.add(new T1Item("t1-3", "PLLENTCRIO", "2506270", "004000", "00540"));
        t1.add(new T1Item("t1-4", "PCHAMER", "2503524", "008490", "00732"));
        return t1;
    }

    private static List<T2Item> defaultT2Items() {
        List<T2Item> t2 = new ArrayList<>();
        t2.add(new T2Item("t2-1", "PYMAM", "32", "0.95", "0201088"));
        t2.add(new T2Item("t2-2", "PECHAMER", "88", "1.02", "0201814"));
        t2.add(new T2Item("t2-3", "PLLENTFSCO", "55", "0.466", "0201058"));
        t2.add(new T2Item("t2-4", "MILPECHFSCO", "180", "0.135", "0201961"));
        t2.add(new T2Item("t2-5", "MUSLFSCO", "104", "", "0201030"));
        t2.add(new T2Item("t2-6", "PIERCDO", "94", "0.423", "0201312"));
        return t2;
    }

    private static List<T12Item> defaultT12Items() {
        List<T12Item> t12 = new ArrayList<>();
        t12.add(new T12Item("t12-1", "PYMAM", "2503538", "00300", "0", "00322", "P"));
        return t12;
    }

    private void writeT1(List<T1Item> items) {
        JSONArray array = new JSONArray();
        for (T1Item item : items) {
            JSONObject json = new JSONObject();
            try {
                json.put("id", item.id).put("name", item.name).put("code", item.code)
                        .put("price", item.price).put("weight", item.weight);
            } catch (Exception ignored) {}
            array.put(json);
        }
        prefs.edit().putString(KEY_T1, array.toString()).apply();
    }

    private void writeT2(List<T2Item> items) {
        JSONArray array = new JSONArray();
        for (T2Item item : items) {
            JSONObject json = new JSONObject();
            try {
                json.put("id", item.id).put("name", item.name).put("quantity", item.quantity)
                        .put("unitPrice", item.unitPrice).put("productCode", item.productCode);
            } catch (Exception ignored) {}
            array.put(json);
        }
        prefs.edit().putString(KEY_T2, array.toString()).apply();
    }

    private void writeT12(List<T12Item> items) {
        JSONArray array = new JSONArray();
        for (T12Item item : items) {
            JSONObject json = new JSONObject();
            try {
                json.put("id", item.id).put("name", item.name).put("first", item.first)
                        .put("second", item.second).put("third", item.third)
                        .put("measure", item.measure).put("suffix", item.suffix);
            } catch (Exception ignored) {}
            array.put(json);
        }
        prefs.edit().putString(KEY_T12, array.toString()).apply();
    }

    private void writeScanned(List<ScannedItem> items) {
        JSONArray array = new JSONArray();
        for (ScannedItem item : items) {
            JSONObject json = new JSONObject();
            try {
                json.put("id", item.id).put("name", item.name).put("payload", item.payload)
                        .put("kind", item.kind).put("weight", item.weight).put("price", item.price);
            } catch (Exception ignored) {}
            array.put(json);
        }
        prefs.edit().putString(KEY_SCANNED, array.toString()).apply();
    }

    private void writeTrash(List<TrashItem> items) {
        JSONArray array = new JSONArray();
        for (TrashItem item : items) {
            JSONObject json = new JSONObject();
            try {
                json.put("trashId", item.trashId).put("section", item.section)
                        .put("productId", item.productId).put("name", item.name)
                        .put("data", item.data);
            } catch (Exception ignored) {}
            array.put(json);
        }
        prefs.edit().putString(KEY_TRASH, array.toString()).apply();
    }

    private static List<T1Item> orderT1(List<T1Item> items, List<String> ids) {
        List<T1Item> ordered = new ArrayList<>();
        for (String id : ids) for (T1Item item : items) {
            if (item.id.equals(id) && !ordered.contains(item)) ordered.add(item);
        }
        for (T1Item item : items) if (!ordered.contains(item)) ordered.add(item);
        return ordered;
    }

    private static List<T2Item> orderT2(List<T2Item> items, List<String> ids) {
        List<T2Item> ordered = new ArrayList<>();
        for (String id : ids) for (T2Item item : items) {
            if (item.id.equals(id) && !ordered.contains(item)) ordered.add(item);
        }
        for (T2Item item : items) if (!ordered.contains(item)) ordered.add(item);
        return ordered;
    }

    private static List<T12Item> orderT12(List<T12Item> items, List<String> ids) {
        List<T12Item> ordered = new ArrayList<>();
        for (String id : ids) for (T12Item item : items) {
            if (item.id.equals(id) && !ordered.contains(item)) ordered.add(item);
        }
        for (T12Item item : items) if (!ordered.contains(item)) ordered.add(item);
        return ordered;
    }

    public static final class T1Item {
        public final String id;
        public final String name;
        public final String code;
        public final String price;
        public final String weight;

        public T1Item(String id, String name, String code, String price, String weight) {
            this.id = id; this.name = name; this.code = code; this.price = price; this.weight = weight;
        }
    }

    public static final class T3Item {
        public final String id;
        public final String name;
        public final String code;
        public final String price;
        public final String weight;

        public T3Item(String id, String name, String code, String price, String weight) {
            this.id = id; this.name = name; this.code = code; this.price = price; this.weight = weight;
        }
    }

    public static final class T2Item {
        public final String id;
        public final String name;
        public final String quantity;
        public final String unitPrice;
        public final String productCode;

        public T2Item(String id, String name, String quantity, String unitPrice, String productCode) {
            this.id = id; this.name = name; this.quantity = quantity;
            this.unitPrice = unitPrice; this.productCode = productCode;
        }
    }

    public static final class T12Item {
        public final String id;
        public final String name;
        public final String first;
        public final String second;
        public final String third;
        public final String measure;
        public final String suffix;

        public T12Item(String id, String name, String first, String second, String third,
                       String measure, String suffix) {
            this.id = id; this.name = name; this.first = first; this.second = second;
            this.third = third; this.measure = measure; this.suffix = suffix;
        }
    }

    public static final class ScannedItem {
        public final String id;
        public final String name;
        public final String payload;
        public final String kind;
        public final String weight;
        /** Precio aproximado (se muestra como ~$); vacío si no se registró. */
        public final String price;

        public ScannedItem(String id, String name, String payload, String kind, String weight) {
            this(id, name, payload, kind, weight, "");
        }

        public ScannedItem(String id, String name, String payload, String kind, String weight, String price) {
            this.id = id;
            this.name = name;
            this.payload = payload;
            this.kind = kind;
            this.weight = weight;
            this.price = price == null ? "" : price;
        }
    }

    public static final class TrashItem {
        public final String trashId;
        public final String section;
        public final String productId;
        public final String name;
        public final JSONObject data;

        public TrashItem(String trashId, String section, String productId, String name, JSONObject data) {
            this.trashId = trashId;
            this.section = section;
            this.productId = productId;
            this.name = name;
            this.data = data;
        }
    }
}
