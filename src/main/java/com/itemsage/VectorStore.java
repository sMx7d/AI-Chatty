package com.itemsage;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Stores embeddings as 8-bit numbers (about 1 KB per item) and searches them by cosine similarity. */
final class VectorStore {
    private static final int MAGIC = 0x49535632;

    record Scored(String id, float score) {}

    static final class Vec {
        final long hash;
        final float scale;
        final byte[] q;

        Vec(long hash, float scale, byte[] q) { this.hash = hash; this.scale = scale; this.q = q; }
    }

    final ConcurrentHashMap<String, Vec> map = new ConcurrentHashMap<>();
    final String model;
    volatile int dims;

    VectorStore(String model) { this.model = model; }

    int size() { return map.size(); }

    boolean isEmpty() { return map.isEmpty() || dims == 0; }

    void retainOnly(Set<String> ids) { map.keySet().retainAll(ids); }

    static float[] normalize(float[] v) {
        double s = 0;
        for (float x : v) s += (double) x * x;
        s = Math.sqrt(s);
        if (s == 0) return v;
        float[] o = new float[v.length];
        for (int i = 0; i < v.length; i++) o[i] = (float) (v[i] / s);
        return o;
    }

    static Vec quantize(long hash, float[] v) {
        float max = 0;
        for (float x : v) max = Math.max(max, Math.abs(x));
        byte[] q = new byte[v.length];
        if (max > 0) {
            for (int i = 0; i < v.length; i++) q[i] = (byte) Math.round(v[i] / max * 127f);
        }
        return new Vec(hash, max, q);
    }

    List<Scored> search(float[] query, int k) {
        List<Scored> out = new ArrayList<>();
        if (isEmpty() || query.length != dims) return out;
        PriorityQueue<Scored> heap = new PriorityQueue<>(k + 1, Comparator.comparingDouble(Scored::score));
        for (Map.Entry<String, Vec> en : map.entrySet()) {
            Vec v = en.getValue();
            byte[] b = v.q;
            if (b.length != query.length) continue;
            float dot = 0;
            for (int i = 0; i < b.length; i++) dot += query[i] * b[i];
            float s = dot * v.scale / 127f;
            if (heap.size() < k) heap.add(new Scored(en.getKey(), s));
            else if (s > heap.peek().score()) {
                heap.poll();
                heap.add(new Scored(en.getKey(), s));
            }
        }
        out.addAll(heap);
        out.sort((a, b) -> Float.compare(b.score(), a.score()));
        return out;
    }

    synchronized void save(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        try (DataOutputStream o = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp), 1 << 16))) {
            o.writeInt(MAGIC);
            o.writeUTF(model);
            o.writeInt(dims);
            o.writeInt(map.size());
            for (Map.Entry<String, Vec> en : map.entrySet()) {
                Vec v = en.getValue();
                o.writeUTF(en.getKey());
                o.writeLong(v.hash);
                o.writeFloat(v.scale);
                o.write(v.q);
            }
        }
        try {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** Loads the cache, or returns an empty store if missing, corrupt or made with another model. */
    static VectorStore load(Path file, String model) {
        VectorStore s = new VectorStore(model);
        if (!Files.exists(file)) return s;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file), 1 << 16))) {
            if (in.readInt() != MAGIC) throw new IOException("bad magic");
            String m = in.readUTF();
            int d = in.readInt();
            int count = in.readInt();
            if (!m.equals(model) || d <= 0 || d > 8192 || count < 0) throw new IOException("model/dims mismatch");
            for (int i = 0; i < count; i++) {
                String id = in.readUTF();
                long hash = in.readLong();
                float scale = in.readFloat();
                byte[] q = new byte[d];
                in.readFully(q);
                s.map.put(id, new Vec(hash, scale, q));
            }
            s.dims = d;
            Log.info("Loaded vector cache: " + s.map.size() + " items (" + d + " dims)");
        } catch (Exception e) {
            Log.warn("Vector cache unusable, rebuilding from scratch: " + e);
            s.map.clear();
            s.dims = 0;
        }
        return s;
    }
}
