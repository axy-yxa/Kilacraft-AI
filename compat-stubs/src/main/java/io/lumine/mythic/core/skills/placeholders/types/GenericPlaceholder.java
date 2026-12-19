// 编译桩：由 StubGen 依据 Mythic-Dist-5.12.0.jar 生成，只含签名、不含实现，不进发布包。请勿手工修改；重新生成方式见模块说明。
package io.lumine.mythic.core.skills.placeholders.types;

/**
 * io.lumine.mythic.core.skills.placeholders.types.GenericPlaceholder 的编译桩。
 *
 * @author Zm_Mmm
 * @since 2026-12-15
 */
public abstract class GenericPlaceholder<T extends java.lang.Object> implements io.lumine.mythic.core.skills.placeholders.Placeholder, io.lumine.mythic.core.skills.placeholders.types.GenericPlaceholderTypes.GenericPlaceholderTyping<T> {
    protected final io.lumine.mythic.core.skills.placeholders.types.GenericPlaceholder.GenericPlaceholderArguments instanceData;
    protected final io.lumine.mythic.core.skills.placeholders.PlaceholderExecutor manager;
    protected final io.lumine.mythic.core.skills.placeholders.segments.PlaceholderSegmentsManager placeholderSegmentsManager;
    protected final java.lang.String[] args;
    protected final java.util.concurrent.atomic.AtomicInteger usedPlaceholderArguments;
    protected java.util.List<io.lumine.mythic.core.skills.placeholders.segments.types.MetaKeywordsSegment> metaKeywords;
    protected boolean metaKeywordsHaveBeenInitialized;
    protected final io.lumine.mythic.api.skills.placeholders.PlaceholderString defaultValue;
    protected io.lumine.mythic.core.skills.placeholders.types.GenericPlaceholder.MetaKeywordParser<T> metaKeywordParser;
    public GenericPlaceholder(io.lumine.mythic.core.skills.placeholders.types.GenericPlaceholder.GenericPlaceholderArguments p0) {
        this.instanceData = null;
        this.manager = null;
        this.placeholderSegmentsManager = null;
        this.args = null;
        this.usedPlaceholderArguments = null;
        this.defaultValue = null;
        throw new UnsupportedOperationException("compile-time stub");
    }
    protected void initializeMetaKeywords() { throw new UnsupportedOperationException("compile-time stub"); }
    protected java.lang.String applyMetaKeywords(io.lumine.mythic.core.skills.placeholders.PlaceholderContext p0, T p1) { throw new UnsupportedOperationException("compile-time stub"); }
    protected java.lang.String applyWithTypeConversion(io.lumine.mythic.core.skills.placeholders.PlaceholderContext p0, T p1) { throw new UnsupportedOperationException("compile-time stub"); }
    protected final java.lang.String applyDirectly(io.lumine.mythic.core.skills.placeholders.PlaceholderContext p0, T p1) { throw new UnsupportedOperationException("compile-time stub"); }
    public java.lang.String apply(io.lumine.mythic.core.skills.placeholders.PlaceholderContext p0) { throw new UnsupportedOperationException("compile-time stub"); }
    public abstract T applyWithMetaKeywords(io.lumine.mythic.core.skills.placeholders.PlaceholderContext p0);
    public final io.lumine.mythic.core.skills.placeholders.segments.types.ResolvedPlaceholderSegment<io.lumine.mythic.api.skills.placeholders.PlaceholderString> getPlaceholderString(java.lang.Integer p0, java.lang.String... p1) { throw new UnsupportedOperationException("compile-time stub"); }
    public final io.lumine.mythic.core.skills.placeholders.segments.types.ResolvedPlaceholderSegment<io.lumine.mythic.api.skills.placeholders.PlaceholderString> getPlaceholderString(java.lang.Integer p0, io.lumine.mythic.core.skills.placeholders.segments.SegmentSource p1, java.lang.String... p2) { throw new UnsupportedOperationException("compile-time stub"); }
    public final <U extends java.lang.Object>io.lumine.mythic.core.skills.placeholders.segments.PlaceholderSegmentResolver.PlaceholderSegmentResolverBuilder<U> getResolver() { throw new UnsupportedOperationException("compile-time stub"); }
    public final <U extends java.lang.Object>io.lumine.mythic.core.skills.placeholders.segments.types.ResolvedPlaceholderSegment<U> getPlaceholder(java.lang.Integer p0, io.lumine.mythic.core.skills.placeholders.segments.SegmentSource p1, java.util.function.Function<io.lumine.mythic.api.config.MythicLineConfig, U> p2, java.util.function.Function<java.lang.String, U> p3) { throw new UnsupportedOperationException("compile-time stub"); }
    public io.lumine.mythic.core.skills.placeholders.types.GenericPlaceholder.GenericPlaceholderArguments getInstanceData() { throw new UnsupportedOperationException("compile-time stub"); }
    public io.lumine.mythic.core.skills.placeholders.segments.PlaceholderSegmentsManager getPlaceholderSegmentsManager() { throw new UnsupportedOperationException("compile-time stub"); }
    public java.util.concurrent.atomic.AtomicInteger getUsedPlaceholderArguments() { throw new UnsupportedOperationException("compile-time stub"); }
    public boolean isMetaKeywordsHaveBeenInitialized() { throw new UnsupportedOperationException("compile-time stub"); }

    /**
     * io.lumine.mythic.core.skills.placeholders.types.GenericPlaceholder.GenericPlaceholderArguments 的编译桩。
     *
     * @author Zm_Mmm
     * @since 2026-12-15
     */
    public static class GenericPlaceholderArguments {
        public final io.lumine.mythic.core.skills.placeholders.PlaceholderExecutor manager;
        public final io.lumine.mythic.api.config.MythicLineConfig config;
        public final java.lang.String unparsedPlaceholder;
        public final short usedPlaceholderArguments;
        public final int extraArgsStartIndex;
        public final java.lang.String[] args;
        protected GenericPlaceholderArguments(io.lumine.mythic.core.skills.placeholders.types.GenericPlaceholder.GenericPlaceholderArguments.GenericPlaceholderArgumentsBuilder<?, ?> p0) {
            this.manager = null;
            this.config = null;
            this.unparsedPlaceholder = null;
            this.usedPlaceholderArguments = 0;
            this.extraArgsStartIndex = 0;
            this.args = null;
            throw new UnsupportedOperationException("compile-time stub");
        }
        public io.lumine.mythic.core.skills.placeholders.segments.PlaceholderSegmentsManager buildPlaceholderSegmentManager() { throw new UnsupportedOperationException("compile-time stub"); }
        public static io.lumine.mythic.core.skills.placeholders.types.GenericPlaceholder.GenericPlaceholderArguments.GenericPlaceholderArgumentsBuilder<?, ?> builder() { throw new UnsupportedOperationException("compile-time stub"); }
        public io.lumine.mythic.core.skills.placeholders.types.GenericPlaceholder.GenericPlaceholderArguments.GenericPlaceholderArgumentsBuilder<?, ?> toBuilder() { throw new UnsupportedOperationException("compile-time stub"); }

        /**
         * io.lumine.mythic.core.skills.placeholders.types.GenericPlaceholder.GenericPlaceholderArguments.GenericPlaceholderArgumentsBuilder 的编译桩。
         *
         * @author Zm_Mmm
         * @since 2026-12-15
         */
        public static abstract class GenericPlaceholderArgumentsBuilder<C extends io.lumine.mythic.core.skills.placeholders.types.GenericPlaceholder.GenericPlaceholderArguments, B extends io.lumine.mythic.core.skills.placeholders.types.GenericPlaceholder.GenericPlaceholderArguments.GenericPlaceholderArgumentsBuilder<C, B>> {
            public GenericPlaceholderArgumentsBuilder() {
                throw new UnsupportedOperationException("compile-time stub");
            }
            protected B $fillValuesFrom(C p0) { throw new UnsupportedOperationException("compile-time stub"); }
            public B manager(io.lumine.mythic.core.skills.placeholders.PlaceholderExecutor p0) { throw new UnsupportedOperationException("compile-time stub"); }
            public B config(io.lumine.mythic.api.config.MythicLineConfig p0) { throw new UnsupportedOperationException("compile-time stub"); }
            public B unparsedPlaceholder(java.lang.String p0) { throw new UnsupportedOperationException("compile-time stub"); }
            public B usedPlaceholderArguments(short p0) { throw new UnsupportedOperationException("compile-time stub"); }
            public B allArg(io.lumine.mythic.core.skills.placeholders.segments.types.GenericPlaceholderSegment p0) { throw new UnsupportedOperationException("compile-time stub"); }
            public B allArgs(java.util.Collection<? extends io.lumine.mythic.core.skills.placeholders.segments.types.GenericPlaceholderSegment> p0) { throw new UnsupportedOperationException("compile-time stub"); }
            public B clearAllArgs() { throw new UnsupportedOperationException("compile-time stub"); }
            public B extraArgsStartIndex(int p0) { throw new UnsupportedOperationException("compile-time stub"); }
            public B wildcardArg(java.lang.Integer p0) { throw new UnsupportedOperationException("compile-time stub"); }
            public B wildcardArgs(java.util.Collection<? extends java.lang.Integer> p0) { throw new UnsupportedOperationException("compile-time stub"); }
            public B clearWildcardArgs() { throw new UnsupportedOperationException("compile-time stub"); }
            public B args(java.lang.String[] p0) { throw new UnsupportedOperationException("compile-time stub"); }
            protected abstract B self();
            public abstract C build();
            public java.lang.String toString() { throw new UnsupportedOperationException("compile-time stub"); }
        }
    }

    /**
     * io.lumine.mythic.core.skills.placeholders.types.GenericPlaceholder.MetaKeywordParser 的编译桩。
     *
     * @author Zm_Mmm
     * @since 2026-12-15
     */
    public interface MetaKeywordParser<T extends java.lang.Object> {
        java.lang.String apply(io.lumine.mythic.core.skills.placeholders.PlaceholderContext p0, T p1);
    }
}
