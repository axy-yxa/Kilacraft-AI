// 编译桩：由 StubGen 依据 Mythic-Dist-5.12.0.jar 生成，只含签名、不含实现，不进发布包。请勿手工修改；重新生成方式见模块说明。
package io.lumine.mythic.core.skills.placeholders.types;

/**
 * io.lumine.mythic.core.skills.placeholders.types.EntityScopedPlaceholder 的编译桩。
 *
 * @author Zm_Mmm
 * @since 2026-12-15
 */
public abstract class EntityScopedPlaceholder<T extends java.lang.Object> extends io.lumine.mythic.core.skills.placeholders.types.GenericPlaceholder<T> {
    protected final io.lumine.mythic.core.skills.placeholders.types.EntityScopedPlaceholder.ScopedEntityGetter getEntity;
    protected final io.lumine.mythic.core.skills.placeholders.types.EntityScopedPlaceholder.ScopedLocationGetter getLocation;
    public EntityScopedPlaceholder(io.lumine.mythic.core.skills.placeholders.types.EntityScopedPlaceholder.EntityScopedPlaceholderArguments p0) {
        super(p0);
        this.getEntity = null;
        this.getLocation = null;
        throw new UnsupportedOperationException("compile-time stub");
    }
    protected final io.lumine.mythic.core.mobs.ActiveMob getActiveMob(io.lumine.mythic.core.skills.placeholders.PlaceholderContext p0) { throw new UnsupportedOperationException("compile-time stub"); }
    protected final io.lumine.mythic.core.mobs.ActiveMob getActiveMob(io.lumine.mythic.api.adapters.AbstractEntity p0) { throw new UnsupportedOperationException("compile-time stub"); }
    public T applyWithMetaKeywords(io.lumine.mythic.core.skills.placeholders.PlaceholderContext p0) { throw new UnsupportedOperationException("compile-time stub"); }
    public abstract T applyToScope(io.lumine.mythic.core.skills.placeholders.PlaceholderContext p0);
    public static java.lang.String getName(io.lumine.mythic.api.adapters.AbstractEntity p0) { throw new UnsupportedOperationException("compile-time stub"); }

    /**
     * io.lumine.mythic.core.skills.placeholders.types.EntityScopedPlaceholder.EntityScopedPlaceholderArguments 的编译桩。
     *
     * @author Zm_Mmm
     * @since 2026-12-15
     */
    public static class EntityScopedPlaceholderArguments extends io.lumine.mythic.core.skills.placeholders.types.GenericPlaceholder.GenericPlaceholderArguments {
        public final io.lumine.mythic.core.skills.placeholders.types.EntityScopedPlaceholder.TargetSource source;
        protected EntityScopedPlaceholderArguments(io.lumine.mythic.core.skills.placeholders.types.EntityScopedPlaceholder.EntityScopedPlaceholderArguments.EntityScopedPlaceholderArgumentsBuilder<?, ?> p0) {
            super(p0);
            this.source = null;
            throw new UnsupportedOperationException("compile-time stub");
        }
        public static io.lumine.mythic.core.skills.placeholders.types.EntityScopedPlaceholder.EntityScopedPlaceholderArguments.EntityScopedPlaceholderArgumentsBuilder<?, ?> builder() { throw new UnsupportedOperationException("compile-time stub"); }
        public io.lumine.mythic.core.skills.placeholders.types.EntityScopedPlaceholder.EntityScopedPlaceholderArguments.EntityScopedPlaceholderArgumentsBuilder<?, ?> toBuilder() { throw new UnsupportedOperationException("compile-time stub"); }

        /**
         * io.lumine.mythic.core.skills.placeholders.types.EntityScopedPlaceholder.EntityScopedPlaceholderArguments.EntityScopedPlaceholderArgumentsBuilder 的编译桩。
         *
         * @author Zm_Mmm
         * @since 2026-12-15
         */
        public static abstract class EntityScopedPlaceholderArgumentsBuilder<C extends io.lumine.mythic.core.skills.placeholders.types.EntityScopedPlaceholder.EntityScopedPlaceholderArguments, B extends io.lumine.mythic.core.skills.placeholders.types.EntityScopedPlaceholder.EntityScopedPlaceholderArguments.EntityScopedPlaceholderArgumentsBuilder<C, B>> extends io.lumine.mythic.core.skills.placeholders.types.GenericPlaceholder.GenericPlaceholderArguments.GenericPlaceholderArgumentsBuilder<C, B> {
            public EntityScopedPlaceholderArgumentsBuilder() {
                super();
                throw new UnsupportedOperationException("compile-time stub");
            }
            protected B $fillValuesFrom(C p0) { throw new UnsupportedOperationException("compile-time stub"); }
            public B source(io.lumine.mythic.core.skills.placeholders.types.EntityScopedPlaceholder.TargetSource p0) { throw new UnsupportedOperationException("compile-time stub"); }
            protected abstract B self();
            public abstract C build();
            public java.lang.String toString() { throw new UnsupportedOperationException("compile-time stub"); }
        }
    }

    /**
     * io.lumine.mythic.core.skills.placeholders.types.EntityScopedPlaceholder.ScopedEntityGetter 的编译桩。
     *
     * @author Zm_Mmm
     * @since 2026-12-15
     */
    protected interface ScopedEntityGetter {
        io.lumine.mythic.api.adapters.AbstractEntity get(io.lumine.mythic.core.skills.placeholders.PlaceholderContext p0);
    }

    /**
     * io.lumine.mythic.core.skills.placeholders.types.EntityScopedPlaceholder.ScopedLocationGetter 的编译桩。
     *
     * @author Zm_Mmm
     * @since 2026-12-15
     */
    protected interface ScopedLocationGetter {
        io.lumine.mythic.api.adapters.AbstractLocation get(io.lumine.mythic.core.skills.placeholders.PlaceholderContext p0);
    }

    /**
     * io.lumine.mythic.core.skills.placeholders.types.EntityScopedPlaceholder.TargetSource 的编译桩。
     *
     * @author Zm_Mmm
     * @since 2026-12-15
     */
    public enum TargetSource {
        CASTER,
        TARGET,
        TRIGGER,
        PARENT,
        OWNER;
        public java.lang.String[] getScopeAliases() { throw new UnsupportedOperationException("compile-time stub"); }
    }
}
