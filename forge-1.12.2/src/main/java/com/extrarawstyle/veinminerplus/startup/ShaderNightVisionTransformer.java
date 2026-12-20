package com.extrarawstyle.veinminerplus.startup;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import net.minecraft.launchwrapper.IClassTransformer;

public final class ShaderNightVisionTransformer implements IClassTransformer {
    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null || !"net.optifine.shaders.Shaders".equals(transformedName)) {
            return bytes;
        }
        ClassNode type = new ClassNode();
        new ClassReader(bytes).accept(type, 0);
        for (MethodNode method : type.methods) {
            if (!"useProgram".equals(method.name)) {
                continue;
            }
            for (AbstractInsnNode instruction : method.instructions.toArray()) {
                if (instruction.getOpcode() == Opcodes.GETSTATIC) {
                    FieldInsnNode field = (FieldInsnNode) instruction;
                    if (type.name.equals(field.owner) && "nightVision".equals(field.name) && "F".equals(field.desc)) {
                        // Replace only the uniform value on the stack, leaving OptiFine's cached value intact.
                        method.instructions.insert(field, new MethodInsnNode(Opcodes.INVOKESTATIC,
                                "com/extrarawstyle/veinminerplus/VeinMinerPlusClient", "shaderNightVision", "(F)F", false));
                        ClassWriter writer = new ClassWriter(0);
                        type.accept(writer);
                        return writer.toByteArray();
                    }
                }
            }
        }
        return bytes;
    }
}
