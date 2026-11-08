package dev.orthlib.verification.coverage.geometry;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.chunk.ChunkCompileTaskGenerator;
import net.minecraft.client.renderer.chunk.CompiledChunk;
import net.minecraft.client.renderer.chunk.RenderChunk;
import net.minecraft.util.BlockRenderLayer;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Observes a real nonempty native chunk; the native dispatcher owns completion and upload. */
final class GeometryChunk extends RenderChunk {
    private final Minecraft minecraft;
    private final GeometryModels models;
    private final Map<ChunkCompileTaskGenerator, Attempt> tasks = new ConcurrentHashMap<>();
    private final Map<CompiledChunk, Attempt> compiled = new ConcurrentHashMap<>();
    final List<Attempt> attempts = new ArrayList<>();
    volatile Throwable failure;

    GeometryChunk(Minecraft minecraft, GeometryModels models) {
        super(minecraft.world, minecraft.renderGlobal, 821743); this.minecraft = minecraft; this.models = models;
        setPosition(0,0,0);
    }
    @Override public ChunkCompileTaskGenerator makeCompileTaskChunk() {
        GeometryModels.owner();
        if (attempts.size() >= 6) throw new IllegalStateException("Geometry request bound exceeded");
        var task = super.makeCompileTaskChunk();
        Attempt attempt = new Attempt(attempts.size()+1, models.current.id(), Thread.currentThread().threadId());
        tasks.put(task, attempt); attempts.add(attempt); return task;
    }
    Attempt latest() { return attempts.getLast(); }
    @Override public void rebuildChunk(float x,float y,float z,ChunkCompileTaskGenerator task) {
        Attempt attempt = tasks.get(task);
        if (attempt == null) throw new IllegalStateException("Uncaptured geometry request");
        attempt.worker = Thread.currentThread().threadId();
        try {
            try { org.lwjgl.opengl.GL.getCapabilities(); attempt.noGl = false; }
            catch (IllegalStateException absent) { attempt.noGl = true; }
            super.rebuildChunk(x,y,z,task);
            for (BlockRenderLayer layer : BlockRenderLayer.values()) {
                var buffer = task.getRegionRenderCacheBuilder().getWorldRendererByLayer(layer);
                int vertices = buffer.getVertexCount();
                if (vertices > 0) {
                    ByteBuffer bytes = buffer.getByteBuffer().duplicate().order(ByteOrder.nativeOrder());
                    int count = vertices * 28;
                    attempt.cpu.put(layer, describe(bytes, count));
                }
            }
            attempt.result = task.getCompiledChunk();
            compiled.put(attempt.result, attempt);
        } catch (Throwable problem) {
            failure = problem;
            if (problem instanceof RuntimeException runtime) throw runtime;
            if (problem instanceof Error error) throw error;
            throw new IllegalStateException("Cannot observe native geometry bytes", problem);
        }
    }
    @Override public void setCompiledChunk(CompiledChunk value) {
        Attempt attempt = compiled.get(value);
        super.setCompiledChunk(value);
        if (attempt != null) {
            attempt.publication = Thread.currentThread().threadId();
            attempt.published = true;
        }
    }
    Map<String,Object> inspect(Attempt attempt, String caseId) throws Exception {
        GeometryModels.owner();
        Map<String,Object> layers = new LinkedHashMap<>();
        int previous = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        try {
            for (BlockRenderLayer layer : BlockRenderLayer.values()) {
                if (attempt.result.isLayerEmpty(layer)) continue;
                getVertexBufferByLayer(layer.ordinal()).bindBuffer();
                int bytes = GL15.glGetBufferParameteri(GL15.GL_ARRAY_BUFFER,GL15.GL_BUFFER_SIZE);
                if (bytes == 0) continue;
                if (bytes < 0 || bytes > 4*1024*1024 || bytes%112!=0) throw new IllegalStateException("Unbounded or nonquad native VBO");
                ByteBuffer data = BufferUtils.createByteBuffer(bytes).order(ByteOrder.nativeOrder());
                GL15.glGetBufferSubData(GL15.GL_ARRAY_BUFFER,0,data);
                Map<String,Object> uploaded = describe(data,bytes);
                var cpu = attempt.cpu.get(layer);
                NativeAttributeOracles.require(cpu != null && cpu.get("sha256").equals(uploaded.get("sha256")), "Native upload differs from completed worker bytes");
                var retained = new LinkedHashMap<String,Object>(uploaded); retained.put("cpuSha256",cpu.get("sha256"));
                layers.put(layer.name(),retained);
            }
        } finally { GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,previous); }
        var iron=models.current.full().borrowModel(models.current.atlas()).getParticleTexture();
        var gold=models.current.overlay().borrowModel(models.current.atlas()).getParticleTexture();
        return Map.of("id",caseId,"request",attempt.id,"generation",attempt.generation,"captureThread",attempt.capture,
            "workerThread",attempt.worker,"publicationThread",attempt.publication,"workerGlAbsent",attempt.noGl,"layers",layers,
            "spriteBounds",Map.of("iron",List.of(iron.getMinU(),iron.getMaxU(),iron.getMinV(),iron.getMaxV()),
                "gold",List.of(gold.getMinU(),gold.getMaxU(),gold.getMinV(),gold.getMaxV()),
                "catalog",models.current.spriteBounds()),"styleCases",NativeMaterialPolicies.representativeWorldCases());
    }
    private static Map<String,Object> describe(ByteBuffer data,int bytes) throws Exception {
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        var copy=data.duplicate(); copy.position(0); copy.limit(bytes); digest.update(copy);
        Map<String,List<int[]>> objects = new LinkedHashMap<>();
        for(String name:List.of("machine","pipe","frame","cable","fluid","item","optical","laser"))objects.put(name,new ArrayList<>());
        int lit=0;
        for(int offset=0;offset<bytes;offset+=112) {
            for(int vertex=0;vertex<4;vertex++) {
                int base=offset+vertex*28;
                for(int component:new int[]{0,4,8,16,20}) NativeAttributeOracles.require(Float.isFinite(data.getFloat(base+component)),"Native finite attribute");
                int block=Short.toUnsignedInt(data.getShort(base+24)),sky=Short.toUnsignedInt(data.getShort(base+26));
                NativeAttributeOracles.require(block<=240 && sky<=240,"Native light bounds");
                if(block>0 || sky>0) lit++;
            }
            for(var entry:objects.entrySet()) {
                int x=switch(entry.getKey()){case "machine","cable","optical"->2;case "pipe","fluid","laser"->6;default->10;};
                int z=switch(entry.getKey()){case "machine","pipe","frame"->4;case "cable","fluid","item"->9;default->13;};
                boolean inside=true;
                for(int vertex=0;vertex<4;vertex++) {
                    int base=offset+vertex*28;
                    float vx=data.getFloat(base),vy=data.getFloat(base+4),vz=data.getFloat(base+8);
                    inside &= vx>=x-.01 && vx<=x+1.01 && vy>=11.99 && vy<=13.01 && vz>=z-.01 && vz<=z+1.01;
                }
                if(inside) { int[] words=new int[28]; for(int i=0;i<28;i++)words[i]=data.getInt(offset+i*4); entry.getValue().add(words); }
            }
        }
        int[] words = new int[bytes/4]; for(int i=0;i<words.length;i++)words[i]=data.getInt(i*4);
        return Map.of("bytes",bytes,"vertices",bytes/28,"litVertices",lit,"sha256",HexFormat.of().formatHex(digest.digest()),"objects",objects,"words",words);
    }
    static final class Attempt {
        final int id,generation; final long capture; volatile long worker,publication; volatile boolean noGl,published;
        final Map<BlockRenderLayer,Map<String,Object>> cpu=new LinkedHashMap<>(); volatile CompiledChunk result;
        Attempt(int id,int generation,long capture){this.id=id;this.generation=generation;this.capture=capture;}
    }
}
