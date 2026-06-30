package com.lguplus.wafful.plugins.concat.detect;

import java.util.List;

import org.objectweb.asm.Handle;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 단일 메서드를 방문하며 {@code StringConcatFactory.makeConcatWithConstants} invokedynamic을
 * 찾아 arity가 임계값을 초과하면 {@link Finding}을 기록한다.
 *
 * <p>FR-D-03/04/05/06/07, §5.1 ASM 핵심 구현 참조.
 */
final class ConcatMethodVisitor extends MethodVisitor {

    private static final String SCF_OWNER = "java/lang/invoke/StringConcatFactory";
    private static final String SCF_NAME = "makeConcatWithConstants";

    private final String className;
    private final String methodName;
    private final String methodDescriptor;
    private final int threshold;
    private final List<Finding> sink;

    /** 가장 최근 visitLineNumber로 갱신되는 현재 라인. */
    private int currentLine = -1;

    ConcatMethodVisitor(int api, String className, String methodName, String methodDescriptor,
                        int threshold, List<Finding> sink) {
        super(api);
        this.className = className;
        this.methodName = methodName;
        this.methodDescriptor = methodDescriptor;
        this.threshold = threshold;
        this.sink = sink;
    }

    @Override
    public void visitLineNumber(int line, Label start) {
        this.currentLine = line;
        super.visitLineNumber(line, start);
    }

    @Override
    public void visitInvokeDynamicInsn(String name, String descriptor, Handle bsm, Object... bsmArgs) {
        if (SCF_NAME.equals(name) && SCF_OWNER.equals(bsm.getOwner())) {
            // FR-D-04: arity = 동적 인자(변수 피연산자) 수. 리터럴 상수는 recipe에 인라인되어 제외됨.
            int arity = Type.getArgumentTypes(descriptor).length;
            // FR-D-05: threshold 초과만 보고. (FR-D-07: 라인당 다중 indy 각각 별도 finding)
            if (arity > threshold) {
                sink.add(new Finding(className, methodName, methodDescriptor, currentLine, arity, descriptor));
            }
        }
        super.visitInvokeDynamicInsn(name, descriptor, bsm, bsmArgs);
    }

    static int api() {
        return Opcodes.ASM9;
    }
}
