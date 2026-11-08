package dev.orthlib.verification.coverage.geometry;

import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.CoverageScenario;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.client.event.ModelBakeEvent;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/** R3 geometry, native attributes and real worker/model dispatch in a disposable world. */
public final class GeometryScenario implements CoverageScenario {
    private static final BlockPos MACHINE = new BlockPos(2,12,4);
    private static final List<String> CASES = List.of("full", "inset", "absent", "invalid", "restored", "reloaded");
    private static final List<String> DIRECTIONS = List.of("north", "south", "west", "east", "up", "down");
    private final GeometryModels models = new GeometryModels();
    private final List<Map<String,Object>> worldRows = new ArrayList<>();
    private final List<Map<String,Object>> cameraRows = new ArrayList<>();
    private final List<Integer> buffers = new ArrayList<>();
    private List<Thread> workers = List.of();
    private ChunkRenderDispatcher dispatcher;
    private GeometryChunk chunk;
    private GeometryChunk.Attempt requested;
    private CompletableFuture<Boolean> server;
    private int phase, caseIndex, cameraIndex, captureTick, captureFrame, plansCreated;
    private boolean stopped, deleted, completed, closeRecorded;
    private int atlasTexture;
    private float originalFov;
    private boolean fovCaptured;
    @Override public String group() { return "geometry"; }
    @SubscribeEvent public void blocks(RegistryEvent.Register<Block> event) { models.blocks(event); }
    @SubscribeEvent public void items(RegistryEvent.Register<Item> event) { models.items(event); }
    @SubscribeEvent public void mappings(ModelRegistryEvent event) { models.mappings(event); }
    @SubscribeEvent public void baked(ModelBakeEvent event) { models.bake(event); }

    @Override public void prepareServer(WorldServer world, EntityPlayerMP player, BlockPos origin) {
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)world.getChunk(x,z);
        world.setBlockState(MACHINE,models.machine.getDefaultState(),3);
        world.setBlockState(new BlockPos(6,12,4),models.pipe.getDefaultState(),3);
        world.setBlockState(new BlockPos(10,12,4),models.frame.getDefaultState(),3);
        int[][] stylePositions={{2,12,9},{6,12,9},{10,12,9},{2,12,13},{6,12,13}};
        for(int index=0;index<models.styles.size();index++) {
            int[] position=stylePositions[index];world.setBlockState(new BlockPos(position[0],position[1],position[2]),models.styles.get(index).getDefaultState(),3);
        }
        world.setBlockState(new BlockPos(3,13,3),Blocks.STONE.getDefaultState(),3);
        world.setBlockState(new BlockPos(6,13,7),Blocks.GLOWSTONE.getDefaultState(),3);
        player.capabilities.isFlying=true;player.sendPlayerAbilities();
        player.connection.setPlayerLocation(6.5,11, -11.5,0,0);
    }
    @Override public boolean clientReady(CoverageContext context) {
        if(context.minecraft.world.getBlockState(MACHINE).getBlock()!=models.machine
            ||context.minecraft.world.getBlockState(new BlockPos(6,12,4)).getBlock()!=models.pipe
            ||context.minecraft.world.getBlockState(new BlockPos(10,12,4)).getBlock()!=models.frame
            ||context.minecraft.world.getBlockState(new BlockPos(6,13,7)).getBlock()!=Blocks.GLOWSTONE
            ||context.minecraft.world.getBlockState(new BlockPos(3,13,3)).getBlock()!=Blocks.STONE
            ||!context.minecraft.world.isAreaLoaded(new BlockPos(-1,0,-1),new BlockPos(16,16,16)))return false;
        int[][] positions={{2,12,9},{6,12,9},{10,12,9},{2,12,13},{6,12,13}};
        for(int index=0;index<models.styles.size();index++) {
            int[] position=positions[index];
            if(context.minecraft.world.getBlockState(new BlockPos(position[0],position[1],position[2])).getBlock()!=models.styles.get(index))return false;
        }
        return true;
    }
    @Override public void start(CoverageContext context) throws Exception {
        context.requireOwner(); models.installTint();
        originalFov=context.minecraft.gameSettings.fovSetting;fovCaptured=true;
        NativeAttributeOracles.run(context,models.current.atlas());
        NativeBlockedPolicies.run(context,models.current.atlas());
        NativeBoundaryPolicies.run(context,models.current.atlas());
        NativeMaterialPolicies.run(context,models.current.atlas());
        NativeOrientedPolicies.run(context,models.current.atlas());
        NativePixelCases.run(context,models.current.atlas());
        NativeLightingCases.run(context,models.current.atlas(),models.machine.getDefaultState(),MACHINE,
            models.tintCalls,models.tintColor,models.throwTint);
        Set<Thread> before=Thread.getAllStackTraces().keySet();
        dispatcher=new ChunkRenderDispatcher(1);
        workers=Thread.getAllStackTraces().keySet().stream().filter(thread->!before.contains(thread)
            &&thread.getName().startsWith("Chunk Batcher ")).toList();
        context.check("owned_workers",workers.size()==2,"Private native dispatcher has exactly two identifiable owned workers");
        context.observed("ownedWorkerThreadIds",workers.stream().map(Thread::threadId).toList());
        chunk=new GeometryChunk(context.minecraft,models);
        int previous=GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        try {for(var layer:net.minecraft.util.BlockRenderLayer.values()) {
            chunk.getVertexBufferByLayer(layer.ordinal()).bindBuffer();buffers.add(GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING));
        }}finally{GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,previous);}
        request();
    }
    private void request() {
        if(!dispatcher.updateChunkLater(chunk))throw new IllegalStateException("Native geometry request rejected");
        requested=chunk.latest();phase=0;
    }
    @Override public boolean frame(CoverageContext context) throws Exception {
        if(completed)return true;
        if(chunk.failure!=null)throw new IllegalStateException("Native geometry worker failed",chunk.failure);
        dispatcher.runChunkUploads(System.nanoTime()+2_000_000L);
        if(phase==0) {
            if(!requested.published)return false;
            Map<String,Object> row=chunk.inspect(requested,CASES.get(caseIndex));worldRows.add(row);
            int body=count(row,"SOLID","machine"),overlay=count(row,"CUTOUT","machine");
            boolean visible=caseIndex<2||caseIndex>=4;
            context.check("world_"+CASES.get(caseIndex),body==(visible?6:0)&&overlay==(visible?1:0)
                &&count(row,"SOLID","pipe")==30&&count(row,"SOLID","frame")==3&&count(row,"CUTOUT","frame")==2,
                "Actual native worker buffers and uploaded VBOs match the selected immutable machine input and fixed pipe/frame");
            NativeAttributeOracles.require(count(row,"CUTOUT","cable")==16&&count(row,"CUTOUT","fluid")==14
                &&count(row,"CUTOUT","item")==26&&count(row,"CUTOUT","optical")==26&&count(row,"CUTOUT","laser")==26
                &&count(row,"TRANSLUCENT","laser")==12,"Native world material composition counts");
            if(caseIndex<4) {
                int variant=++caseIndex==4?0:caseIndex;
                server=context.server((world,player)->world.setBlockState(MACHINE,models.machine.getDefaultState()
                    .withProperty(GeometryModels.VARIANT,variant),3));phase=1;
            } else if(caseIndex==4) {
                Object previous=models.current.atlas();int generation=models.generations;
                context.minecraft.refreshResources();context.minecraft.renderGlobal.loadRenderers();
                context.check("model_reload",models.generations==generation+1&&models.current.atlas()!=previous,
                    "Actual resource reload installed a new bound native model generation while retaining old worker inputs");
                caseIndex++;request();
            } else { context.minecraft.gameSettings.fovSetting=90;cameraIndex=0;moveCamera(context); }
        } else if(phase==1) {
            if(!server.isDone())return false;server.join();
            int expected=caseIndex==4?0:caseIndex;
            if(context.minecraft.world.getBlockState(MACHINE).getValue(GeometryModels.VARIANT)!=expected)return false;
            request();
        } else if(phase==2) {
            if(!server.isDone())return false;server.join();captureTick=context.ticks();captureFrame=context.frames();phase=3;
        } else if(phase==3) {
            if(context.ticks()-captureTick<12||context.frames()-captureFrame<4)return false;
            context.capture("world_"+DIRECTIONS.get(cameraIndex));
            cameraRows.add(Map.of("direction",DIRECTIONS.get(cameraIndex),"width",context.minecraft.displayWidth,
                "height",context.minecraft.displayHeight,"tick",context.ticks(),"frame",context.frames(),
                "playerPosition",List.of(context.minecraft.player.posX,context.minecraft.player.posY,context.minecraft.player.posZ),
                "yaw",context.minecraft.player.rotationYaw,"pitch",context.minecraft.player.rotationPitch,"fov",context.minecraft.gameSettings.fovSetting));
            if(++cameraIndex<6)moveCamera(context);else finishData(context);
        }
        return completed;
    }
    private void moveCamera(CoverageContext context) {
        double[] p=switch(cameraIndex){case 0->new double[]{6.5,11,-12,0,0};case 1->new double[]{6.5,11,30,180,0};
            case 2->new double[]{-15,11,9,-90,0};case 3->new double[]{28,11,9,90,0};
            case 4->new double[]{6.5,32,9,0,90};default->new double[]{6.5,4.25,9,0,-90};};
        server=context.server((world,player)->{player.connection.setPlayerLocation(p[0],p[1],p[2],(float)p[3],(float)p[4]);return true;});phase=2;
    }
    private void finishData(CoverageContext context) throws Exception {
        long owner=Thread.currentThread().threadId();
        context.check("native_publications",chunk.attempts.size()==6&&chunk.attempts.stream().allMatch(a->a.capture==owner
            &&a.publication==owner&&a.worker!=owner&&a.noGl&&workers.stream().anyMatch(t->t.threadId()==a.worker)),
            "Every observed nonempty chunk rebuilt on an owned native worker and published on the context owner");
        context.check("dynamic_state_callbacks",models.actualCalls.get()>0&&models.extendedCalls.get()>0
            &&models.modelCalls.keySet().stream().anyMatch(key->key.contains(":machine:0:SOLID:worker"))
            &&models.modelCalls.keySet().stream().anyMatch(key->key.contains(":machine:1:SOLID:worker")),
            "Native actual/extended state and immutable per-state machine dispatch both ran on chunk workers");
        context.check("six_world_views",cameraRows.size()==6,"Six real native world views retained after verified numeric matrices and native uploads");
        context.check("world_material_composition",worldRows.size()==6,"All five material families participated in each real native upload; laser emission uses the fixture's explicit TRANSLUCENT layer mapping");
        var calls=new LinkedHashMap<String,Long>();models.modelCalls.entrySet().stream().sorted(Map.Entry.comparingByKey())
            .forEach(entry->calls.put(entry.getKey(),entry.getValue().get()));
        context.data("world",Map.of("schema",1,"scope","real-client-world-native-nonempty-chunk","cases",worldRows,
            "cameras",cameraRows,"actualStateCalls",models.actualCalls.get(),"extendedStateCalls",models.extendedCalls.get(),"modelCalls",calls));
        context.observed("worldCases",6);context.observed("worldViews",6);context.observed("modelGenerations",models.generations);
        completed=true;
    }
    @SuppressWarnings("unchecked") private static int count(Map<String,Object> row,String layer,String object) {
        var layers=(Map<String,Object>)row.get("layers");
        var data=(Map<String,Object>)layers.get(layer);if(data==null)return 0;
        return ((List<?>)((Map<?,?>)data.get("objects")).get(object)).size();
    }
    @Override public void close(CoverageContext context) {
        context.requireOwner();
        if(fovCaptured)context.minecraft.gameSettings.fovSetting=originalFov;
        Throwable problem=null;
        try {if(chunk!=null)chunk.stopCompileTask();}catch(Throwable failure){problem=failure;}
        if(dispatcher!=null&&!stopped) {
            try {dispatcher.stopWorkerThreads();}catch(Throwable failure){if(problem==null)problem=failure;else problem.addSuppressed(failure);}
            for(Thread worker:workers)if(worker.isAlive()) {
                try {worker.join(1000);}catch(InterruptedException interrupted) {
                    Thread.currentThread().interrupt();if(problem==null)problem=interrupted;else problem.addSuppressed(interrupted);break;
                }
            }
            stopped=workers.stream().noneMatch(Thread::isAlive);
        }
        if(!stopped&&dispatcher!=null) {
            var failure=new IllegalStateException("Owned geometry worker still live; resources retained");
            if(problem!=null)failure.addSuppressed(problem);throw failure;
        }
        if(problem!=null)throw new IllegalStateException("Native geometry cleanup failed; resources retained for bounded retry",problem);
        if(chunk!=null&&!deleted){chunk.deleteGlResources();deleted=true;}
        if(closeRecorded)return;
        closeRecorded=true;
        context.check("owned_cleanup",workers.stream().noneMatch(Thread::isAlive)&&buffers.stream().noneMatch(GL15::glIsBuffer),
            "Owned native workers stopped and all private VBOs were deleted on the current context");
        context.observed("ownedBufferIds",List.copyOf(buffers));
        context.observed("deletedBufferIds",buffers.stream().filter(id->!GL15.glIsBuffer(id)).toList());
        context.observed("liveBuffers",buffers.stream().filter(GL15::glIsBuffer).count());
        context.observed("liveWorkers",workers.stream().filter(Thread::isAlive).count());
        plansCreated=models.retained.size();atlasTexture=context.minecraft.getTextureMapBlocks().getGlTextureId();
    }
    @Override public void afterWorldClosed(CoverageContext context) {
        if(!closeRecorded||workers.stream().anyMatch(Thread::isAlive))throw new IllegalStateException("Cannot retire plans before owned cleanup");
        models.retire();
        context.check("plan_retirement",models.retired==plansCreated&&models.current==null,
            "All model generations retired only after the host stopped global native world workers");
        context.check("borrowed_atlas_alive",atlasTexture!=0&&GL11.glIsTexture(atlasTexture),"Retiring CPU plans leaves the borrowed native atlas alive");
        context.observed("plansCreated",plansCreated);context.observed("plansRetired",models.retired);
        context.observed("livePlans",plansCreated-models.retired);context.observed("borrowedAtlasTexture",atlasTexture);
        context.observed("borrowedAtlasAlive",atlasTexture!=0&&GL11.glIsTexture(atlasTexture));
    }
}
