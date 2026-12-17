// 编译桩：由 StubGen 依据 Mythic-Dist-5.12.0.jar 生成，只含签名、不含实现，不进发布包。请勿手工修改；重新生成方式见模块说明。
package io.lumine.mythic.core.utils.annotations;

/**
 * io.lumine.mythic.core.utils.annotations.MythicPlaceholder 的编译桩。
 *
 * @author Zm_Mmm
 * @since 2026-12-15
 */
@java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
public @interface MythicPlaceholder {
    java.lang.String placeholder() default "";
    java.lang.String[] aliases() default {};
    java.lang.String description() default "";
    java.lang.String version() default "4.0";
    boolean premium() default false;
    short usedPlaceholderArguments() default 0;
}
