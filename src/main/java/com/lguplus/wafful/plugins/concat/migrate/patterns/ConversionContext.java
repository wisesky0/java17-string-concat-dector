package com.lguplus.wafful.plugins.concat.migrate.patterns;

/**
 * 패턴 변환에 필요한 부가 정보.
 */
public final class ConversionContext {

    private final boolean withCapacity;
    /** BUILDER_STMT용: 감싸는 문장 앞에 선행 문장을 삽입할 수 있는지(=블록 안에 있는지). */
    private final boolean canHoist;
    /** BUILDER_STMT용: 생성할 StringBuilder 지역변수 이름(충돌 회피 후 결정된 이름). */
    private final String sbName;

    public ConversionContext(boolean withCapacity, boolean canHoist, String sbName) {
        this.withCapacity = withCapacity;
        this.canHoist = canHoist;
        this.sbName = sbName;
    }

    public boolean isWithCapacity() {
        return withCapacity;
    }

    public boolean canHoist() {
        return canHoist;
    }

    public String getSbName() {
        return sbName;
    }
}
