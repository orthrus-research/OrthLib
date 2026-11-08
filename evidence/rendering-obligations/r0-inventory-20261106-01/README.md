# Rendering and CCL behavior obligations

Consumer HEAD: `e966fcccd423444fb38dd90a61b142eb9f448f6c`; dirty source hashes retained.

This inventory assigns proposed responsibilities. All parity/implementation gates remain incomplete.

| Lane | Rows |
| --- | --- |
| Current source | 4766 |
| Historical binary | 2866 |
| Metadata files | 4 |

## Primary workflow references

| Source | Member | CCL targets |
| --- | --- | --- |
| `src/main/java/gregtech/api/cover/CoverRayTracer.java` | `rayTraceCoverableSide(CoverableView, EntityPlayer)` | `codechicken.lib.raytracer.RayTracer` |
| `src/main/java/gregtech/api/cover/CoverRayTracer.java` | `traceCoverSide(RayTraceResult)` | `codechicken.lib.raytracer.CuboidRayTraceResult`, `codechicken.lib.raytracer.IndexedCuboid6` |
| `src/main/java/gregtech/api/gui/resources/ShaderTexture.java` | `<init>(ShaderProgram, ShaderObject)` | `codechicken.lib.render.shader.ShaderObject`, `codechicken.lib.render.shader.ShaderProgram` |
| `src/main/java/gregtech/api/gui/resources/ShaderTexture.java` | `createRawShader(String)` | `codechicken.lib.render.shader.ShaderObject`, `codechicken.lib.render.shader.ShaderObject.ShaderType`, `codechicken.lib.render.shader.ShaderProgram` |
| `src/main/java/gregtech/api/gui/resources/ShaderTexture.java` | `createShader(String)` | `codechicken.lib.render.shader.ShaderObject`, `codechicken.lib.render.shader.ShaderObject.ShaderType`, `codechicken.lib.render.shader.ShaderProgram` |
| `src/main/java/gregtech/api/gui/resources/ShaderTexture.java` | `dispose()` | `codechicken.lib.render.shader.ShaderObject` |
| `src/main/java/gregtech/api/gui/resources/ShaderTexture.java` | `draw(double, double, int, int, Consumer<ShaderProgram.UniformCache>)` | `codechicken.lib.render.shader.ShaderProgram`, `codechicken.lib.render.shader.ShaderProgram.UniformCache` |
| `src/main/java/gregtech/api/gui/resources/ShaderTexture.java` | `field object` | `codechicken.lib.render.shader.ShaderObject` |
| `src/main/java/gregtech/api/gui/resources/ShaderTexture.java` | `field program` | `codechicken.lib.render.shader.ShaderProgram` |
| `src/main/java/gregtech/api/gui/resources/ShaderTexture.java` | `updateRawShader(String)` | `codechicken.lib.render.shader.ShaderObject`, `codechicken.lib.render.shader.ShaderObject.ShaderType`, `codechicken.lib.render.shader.ShaderProgram` |
| `src/main/java/gregtech/client/renderer/handler/MetaTileEntityRenderer.java` | `<class/import/initializer>` | `codechicken.lib.render.block.ICCBlockRenderer`, `codechicken.lib.render.item.IItemRenderer` |
| `src/main/java/gregtech/client/renderer/handler/MetaTileEntityRenderer.java` | `getTransforms()` | `codechicken.lib.util.TransformUtils` |
| `src/main/java/gregtech/client/renderer/handler/MetaTileEntityRenderer.java` | `handleRenderBlockDamage(IBlockAccess, BlockPos, IBlockState, TextureAtlasSprite, BufferBuilder)` | `codechicken.lib.raytracer.IndexedCuboid6`, `codechicken.lib.render.BlockRenderer`, `codechicken.lib.render.CCRenderState`, `codechicken.lib.vec.Cuboid6`, `codechicken.lib.vec.Vector3`, `codechicken.lib.vec.uv.IconTransformation` |
| `src/main/java/gregtech/client/renderer/handler/MetaTileEntityRenderer.java` | `preInit()` | `codechicken.lib.render.block.BlockRenderingRegistry` |
| `src/main/java/gregtech/client/renderer/handler/MetaTileEntityRenderer.java` | `renderBlock(IBlockAccess, BlockPos, IBlockState, BufferBuilder)` | `codechicken.lib.lighting.LightMatrix`, `codechicken.lib.render.CCRenderState`, `codechicken.lib.render.pipeline.IVertexOperation`, `codechicken.lib.vec.Matrix4` |
| `src/main/java/gregtech/client/renderer/handler/MetaTileEntityRenderer.java` | `renderItem(ItemStack, TransformType)` | `codechicken.lib.render.CCRenderState`, `codechicken.lib.render.pipeline.IVertexOperation`, `codechicken.lib.vec.Matrix4` |
| `src/main/java/gregtech/client/renderer/pipe/FluidPipeRenderer.java` | `buildRenderer(PipeRenderContext, BlockPipe<?, ?, ?>, IPipeTile<?, ?>, IPipeType<?>, Material)` | `codechicken.lib.vec.uv.IconTransformation` |
| `src/main/java/gregtech/client/renderer/pipe/ItemPipeRenderer.java` | `buildRenderer(PipeRenderContext, BlockPipe<?, ?, ?>, IPipeTile<?, ?>, IPipeType<?>, Material)` | `codechicken.lib.vec.uv.IconTransformation` |
| `src/main/java/gregtech/client/renderer/pipe/LaserPipeRenderer.java` | `buildRenderer(PipeRenderContext, BlockPipe<?, ?, ?>, IPipeTile<?, ?>, IPipeType<?>, Material)` | `codechicken.lib.vec.uv.IconTransformation` |
| `src/main/java/gregtech/client/renderer/pipe/LaserPipeRenderer.java` | `renderOtherLayers(BlockRenderLayer, CCRenderState, PipeRenderContext)` | `codechicken.lib.render.CCRenderState`, `codechicken.lib.render.pipeline.IVertexOperation`, `codechicken.lib.vec.Cuboid6`, `codechicken.lib.vec.uv.IconTransformation` |
| `src/main/java/gregtech/client/renderer/pipe/OpticalPipeRenderer.java` | `buildRenderer(PipeRenderContext, BlockPipe<?, ?, ?>, IPipeTile<?, ?>, IPipeType<?>, Material)` | `codechicken.lib.vec.uv.IconTransformation` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `<class/import/initializer>` | `codechicken.lib.render.block.ICCBlockRenderer`, `codechicken.lib.render.item.IItemRenderer` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `<init>(BlockPos, LightMatrix, int, int, float)` | `codechicken.lib.lighting.LightMatrix`, `codechicken.lib.render.pipeline.IVertexOperation`, `codechicken.lib.vec.Translation`, `codechicken.lib.vec.uv.IconTransformation` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `addOpenFaceRender(IVertexOperation[])` | `codechicken.lib.render.pipeline.IVertexOperation` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `addOpenFaceRender(boolean, IVertexOperation[])` | `codechicken.lib.render.pipeline.IVertexOperation` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `addRestrictor(TextureAtlasSprite, Border[])` | `codechicken.lib.render.pipeline.IVertexOperation`, `codechicken.lib.vec.uv.IconTransformation` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `addSideRender(IVertexOperation[])` | `codechicken.lib.render.pipeline.IVertexOperation` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `addSideRender(boolean, IVertexOperation[])` | `codechicken.lib.render.pipeline.IVertexOperation` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `field FRAME_RENDER_CUBOID` | `codechicken.lib.vec.Cuboid6` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `field RESTRICTOR_MAP` | `codechicken.lib.render.pipeline.IVertexOperation` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `field blockFaces` | `codechicken.lib.render.BlockRenderer`, `codechicken.lib.render.BlockRenderer.BlockFace` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `field blockedOverlay` | `codechicken.lib.render.pipeline.IVertexOperation` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `field lightMatrix` | `codechicken.lib.lighting.LightMatrix` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `field openFaceRenderer` | `codechicken.lib.render.pipeline.IVertexOperation` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `field pipeSideRenderer` | `codechicken.lib.render.pipeline.IVertexOperation` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `getBaseVertexOperation()` | `codechicken.lib.render.pipeline.IVertexOperation`, `codechicken.lib.vec.Translation` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `getColorOperation()` | `codechicken.lib.render.pipeline.ColourMultiplier` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `getOpenFaceRenderer()` | `codechicken.lib.render.pipeline.IVertexOperation` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `getPipeSideRenderer()` | `codechicken.lib.render.pipeline.IVertexOperation` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `getTransforms()` | `codechicken.lib.util.TransformUtils` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `handleRenderBlockDamage(IBlockAccess, BlockPos, IBlockState, TextureAtlasSprite, BufferBuilder)` | `codechicken.lib.render.BlockRenderer`, `codechicken.lib.render.CCRenderState`, `codechicken.lib.vec.Cuboid6`, `codechicken.lib.vec.Vector3`, `codechicken.lib.vec.uv.IconTransformation` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `preInit()` | `codechicken.lib.render.block.BlockRenderingRegistry` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `renderBlock(IBlockAccess, BlockPos, IBlockState, BufferBuilder)` | `codechicken.lib.lighting.LightMatrix`, `codechicken.lib.render.CCRenderState`, `codechicken.lib.vec.Matrix4` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `renderFace(CCRenderState, IVertexOperation[], EnumFacing, Cuboid6)` | `codechicken.lib.render.BlockRenderer`, `codechicken.lib.render.BlockRenderer.BlockFace`, `codechicken.lib.render.CCRenderState`, `codechicken.lib.render.pipeline.IVertexOperation`, `codechicken.lib.vec.Cuboid6`, `codechicken.lib.vec.Vertex5` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `renderFrame(IPipeTile<?, ?>, BlockPos, CCRenderState, int)` | `codechicken.lib.render.BlockRenderer`, `codechicken.lib.render.BlockRenderer.BlockFace`, `codechicken.lib.render.CCRenderState`, `codechicken.lib.render.pipeline.ColourMultiplier`, `codechicken.lib.render.pipeline.IVertexOperation`, `codechicken.lib.vec.Translation`, `codechicken.lib.vec.Vertex5`, `codechicken.lib.vec.uv.IconTransformation` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `renderItem(ItemStack, TransformType)` | `codechicken.lib.render.CCRenderState` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `renderOpenFace(CCRenderState, PipeRenderContext, EnumFacing, Cuboid6)` | `codechicken.lib.render.CCRenderState`, `codechicken.lib.render.pipeline.IVertexOperation`, `codechicken.lib.vec.Cuboid6` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `renderOtherLayers(BlockRenderLayer, CCRenderState, PipeRenderContext)` | `codechicken.lib.render.CCRenderState` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `renderPipeBlock(CCRenderState, PipeRenderContext)` | `codechicken.lib.render.CCRenderState`, `codechicken.lib.vec.Cuboid6` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `renderPipeCube(CCRenderState, PipeRenderContext, EnumFacing)` | `codechicken.lib.render.CCRenderState`, `codechicken.lib.vec.Cuboid6` |
| `src/main/java/gregtech/client/renderer/pipe/PipeRenderer.java` | `renderPipeSide(CCRenderState, PipeRenderContext, EnumFacing, Cuboid6)` | `codechicken.lib.render.CCRenderState`, `codechicken.lib.render.pipeline.IVertexOperation`, `codechicken.lib.vec.Cuboid6` |
| `src/main/java/gregtech/client/shader/Shaders.java` | `field BLOOM_COMBINE` | `codechicken.lib.render.shader.ShaderObject` |
| `src/main/java/gregtech/client/shader/Shaders.java` | `field BLUR` | `codechicken.lib.render.shader.ShaderObject` |
| `src/main/java/gregtech/client/shader/Shaders.java` | `field COMPOSITE` | `codechicken.lib.render.shader.ShaderObject` |
| `src/main/java/gregtech/client/shader/Shaders.java` | `field DOWN_SAMPLING` | `codechicken.lib.render.shader.ShaderObject` |
| `src/main/java/gregtech/client/shader/Shaders.java` | `field FULL_IMAGE_PROGRAMS` | `codechicken.lib.render.shader.ShaderObject`, `codechicken.lib.render.shader.ShaderProgram` |
| `src/main/java/gregtech/client/shader/Shaders.java` | `field IMAGE_F` | `codechicken.lib.render.shader.ShaderObject` |
| `src/main/java/gregtech/client/shader/Shaders.java` | `field IMAGE_V` | `codechicken.lib.render.shader.ShaderObject` |
| `src/main/java/gregtech/client/shader/Shaders.java` | `field SCANNING` | `codechicken.lib.render.shader.ShaderObject` |
| `src/main/java/gregtech/client/shader/Shaders.java` | `field S_BLUR` | `codechicken.lib.render.shader.ShaderObject` |
| `src/main/java/gregtech/client/shader/Shaders.java` | `field UP_SAMPLING` | `codechicken.lib.render.shader.ShaderObject` |
| `src/main/java/gregtech/client/shader/Shaders.java` | `initShader(ShaderObject, ShaderObject.ShaderType, String)` | `codechicken.lib.render.shader.ShaderObject`, `codechicken.lib.render.shader.ShaderObject.ShaderType` |
| `src/main/java/gregtech/client/shader/Shaders.java` | `initShaders()` | `codechicken.lib.render.shader.ShaderObject`, `codechicken.lib.render.shader.ShaderObject.ShaderType`, `codechicken.lib.render.shader.ShaderProgram` |
| `src/main/java/gregtech/client/shader/Shaders.java` | `loadShader(ShaderObject.ShaderType, String)` | `codechicken.lib.render.shader.ShaderHelper`, `codechicken.lib.render.shader.ShaderObject`, `codechicken.lib.render.shader.ShaderObject.ShaderType` |
| `src/main/java/gregtech/client/shader/Shaders.java` | `renderFullImageInFBO(Framebuffer, ShaderObject, Consumer<ShaderProgram.UniformCache>)` | `codechicken.lib.render.shader.ShaderObject`, `codechicken.lib.render.shader.ShaderProgram`, `codechicken.lib.render.shader.ShaderProgram.UniformCache` |
| `src/main/java/gregtech/client/shader/Shaders.java` | `unloadShader(ShaderObject)` | `codechicken.lib.render.shader.ShaderObject` |

## Evidence boundaries

- Source names/receivers are lexical candidates, not dependency-attributed Java symbols.
- Indirect inherited receivers, external reflection and dynamic class construction require owner review.
- Constant-pool and instruction references do not prove execution or necessity.
- Dispositions are proposed responsibilities; every proofStatus remains incomplete until its own fixture passes.
- Historical binary evidence cannot close current-source addon signature or CCL-absence gates.

Use `obligations.json` for each source line, receiver/member candidate, original expression, file hash,
proposed owner, semantic obligation and required fixture. `parsed-references.json` retains detached
parser output before policy classification. No consumer source, build or installation was modified.
