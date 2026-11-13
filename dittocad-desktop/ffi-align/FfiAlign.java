import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.AccessFlag;
import java.net.URI;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

/**
 * `java FfiAlign.java <wgpu4k-native jar> <out jar>`: wgpu4k's native memory, aligned.
 *
 * <p>wgpu4k's {@code ffi.MemoryAllocator.allocate(long)} asks its arena for memory aligned to one byte and then writes
 * pointers into it. Up to JDK 25 an arena handed back memory aligned for any value anyway; from JDK 28 it packs small
 * allocations, a pointer lands on an odd address, and the JVM refuses to write it ("Target offset 0 is incompatible with
 * alignment constraint 8"), so the GPU never starts. The out jar holds that class with each such allocation asking for
 * eight-byte alignment, and the small class it calls; it goes before wgpu4k's own jar on the classpath.
 */
public class FfiAlign {
    private static final ClassDesc ALIGNED = ClassDesc.of("ffi.AlignedAllocation");
    private static final ClassDesc ALLOCATOR = ClassDesc.of("java.lang.foreign.SegmentAllocator");
    private static final ClassDesc SEGMENT = ClassDesc.of("java.lang.foreign.MemorySegment");
    private static final MethodTypeDesc BY_SIZE = MethodTypeDesc.of(SEGMENT, ConstantDescs.CD_long);
    private static final MethodTypeDesc ALIGNED_BY_SIZE = MethodTypeDesc.of(SEGMENT, ALLOCATOR, ConstantDescs.CD_long);
    private static final MethodTypeDesc SIZE_AND_ALIGNMENT = MethodTypeDesc.of(SEGMENT, ConstantDescs.CD_long, ConstantDescs.CD_long);
    private static final long POINTER_ALIGNMENT = 8;

    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("FfiAlign <wgpu4k-native jar> <out jar>");
        var classFile = ClassFile.of();
        byte[] original;
        try (var jar = FileSystems.newFileSystem(URI.create("jar:" + Path.of(args[0]).toUri()), Map.of())) {
            original = Files.readAllBytes(jar.getPath("ffi/MemoryAllocator.class"));
        }
        var patched = new int[] {0};
        byte[] allocator = classFile.transformClass(classFile.parse(original), ClassTransform.transformingMethodBodies((code, element) -> {
            if (element instanceof InvokeInstruction call && call.owner().asSymbol().equals(ALLOCATOR)
                && call.name().equalsString("allocate") && call.typeSymbol().equals(BY_SIZE)) {
                code.invokestatic(ALIGNED, "allocate", ALIGNED_BY_SIZE);
                patched[0]++;
            } else {
                code.with(element);
            }
        }));
        if (patched[0] == 0) throw new IllegalStateException("ffi.MemoryAllocator no longer allocates by size alone: check wgpu4k");
        byte[] aligned = classFile.build(ALIGNED, type -> type
            .withFlags(AccessFlag.PUBLIC, AccessFlag.FINAL)
            .withMethodBody("allocate", ALIGNED_BY_SIZE, ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, code -> code
                .aload(0).lload(1).ldc(POINTER_ALIGNMENT)
                .invokeinterface(ALLOCATOR, "allocate", SIZE_AND_ALIGNMENT)
                .areturn()));
        var out = Path.of(args[1]);
        Files.createDirectories(out.toAbsolutePath().getParent());
        try (var jar = new JarOutputStream(Files.newOutputStream(out))) {
            for (var entry : Map.of("ffi/MemoryAllocator.class", allocator, "ffi/AlignedAllocation.class", aligned).entrySet()) {
                jar.putNextEntry(new JarEntry(entry.getKey()));
                jar.write(entry.getValue());
                jar.closeEntry();
            }
        }
    }
}
