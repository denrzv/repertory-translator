package com.github.denrzv.repertorytranslator.application.execution;

import com.github.denrzv.repertorytranslator.application.planning.ProfileReader;
import com.github.denrzv.repertorytranslator.application.provider.DispatchPlan;
import com.github.denrzv.repertorytranslator.application.provider.ProviderFactory;
import com.github.denrzv.repertorytranslator.application.provider.ProviderSettingsReader;
import com.github.denrzv.repertorytranslator.application.provider.TranslationProvider;
import com.github.denrzv.repertorytranslator.domain.execution.ExecutionContext;
import com.github.denrzv.repertorytranslator.domain.execution.ExecutionContextContent;
import com.github.denrzv.repertorytranslator.domain.execution.Run;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettings;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettingsFile;
import com.github.denrzv.repertorytranslator.domain.provider.SettingsFingerprint;
import java.util.Objects;

/**
 * Verifies a persisted run and execution context against the published plan binding and each other: the context
 * digest and embedded plan binding, the pinned snapshot and memory/glossary versions, the canonical settings
 * content digest, the current runtime provider contract (contract version, rule versions and prompt identity) and
 * re-derived settings fingerprint, and the pinned pricing profile's original file digest and canonical content
 * digest (execute-translation-runs, design D2 and D15). Messages name the mismatched binding only, never stored
 * content.
 */
public final class ExecutionContextVerifier {

    private final ExecutionContextCodec codec;
    private final ProviderSettingsReader settingsReader;
    private final ProfileReader profiles;
    private final ProviderFactory providerFactory;

    public ExecutionContextVerifier(ExecutionContextCodec codec, ProviderSettingsReader settingsReader,
            ProfileReader profiles, ProviderFactory providerFactory) {
        this.codec = Objects.requireNonNull(codec, "codec");
        this.settingsReader = Objects.requireNonNull(settingsReader, "settingsReader");
        this.profiles = Objects.requireNonNull(profiles, "profiles");
        this.providerFactory = Objects.requireNonNull(providerFactory, "providerFactory");
    }

    public ExecutionContextContent verify(Run run, ExecutionContext context, DispatchPlan plan) {
        Objects.requireNonNull(run, "run");
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(plan, "plan");
        verifyPlanBinding(run, context, plan);
        ExecutionContextContent content = codec.decode(context.contextJson());
        verifyContentBinding(run, plan, content);
        verifySettingsAndRuntimeContract(run, content);
        verifyPricing(run, plan, content);
        return content;
    }

    private static void verifyPlanBinding(Run run, ExecutionContext context, DispatchPlan plan) {
        if (run.planId() != context.planId() || run.planId() != plan.planId()) {
            throw new IllegalStateException("the execution context is not bound to the run's plan");
        }
        if (!run.planDigest().equals(context.planDigest()) || !run.planDigest().equals(plan.planDigest())) {
            throw new IllegalStateException("the execution context is not bound to the run's plan digest");
        }
    }

    private static void verifyContentBinding(Run run, DispatchPlan plan, ExecutionContextContent content) {
        if (content.planId() != plan.planId() || !content.planDigest().equals(plan.planDigest())) {
            throw new IllegalStateException("the persisted execution context content names another plan");
        }
        if (content.provider() != run.provider()) {
            throw new IllegalStateException("the persisted execution context names another provider");
        }
        if (!content.contract().contractVersion().equals(run.contractVersion())) {
            throw new IllegalStateException("the persisted provider contract version differs");
        }
        if (!content.settingsFingerprint().equals(run.settingsFingerprint())) {
            throw new IllegalStateException("the persisted settings fingerprint differs from the context binding");
        }
        verifyPinnedVersions(run, plan, content);
    }

    private static void verifyPinnedVersions(Run run, DispatchPlan plan, ExecutionContextContent content) {
        if (!Objects.equals(content.snapshotRef(), plan.snapshotRef())) {
            throw new IllegalStateException("the persisted execution context snapshotRef differs from the plan");
        }
        if (content.memoryOnly() != plan.memoryOnly()) {
            throw new IllegalStateException("the persisted execution context memoryOnly differs from the plan");
        }
        if (content.memoryRevision() != plan.memoryRevision()) {
            throw new IllegalStateException("the persisted execution context memory revision differs from the plan");
        }
        if (content.glossaryVersion() != plan.glossaryVersion()) {
            throw new IllegalStateException("the persisted execution context glossary version differs from the plan");
        }
        if (run.memoryRevision() != plan.memoryRevision() || run.memoryRevision() != content.memoryRevision()) {
            throw new IllegalStateException("the persisted run memory revision differs from the published plan");
        }
        if (run.glossaryVersion() != plan.glossaryVersion()
                || run.glossaryVersion() != content.glossaryVersion()) {
            throw new IllegalStateException("the persisted run glossary version differs from the published plan");
        }
    }

    private void verifySettingsAndRuntimeContract(Run run, ExecutionContextContent content) {
        if (!ExecutionContext.sha256(run.settingsJson()).equals(content.settingsContentDigest())) {
            throw new IllegalStateException("the persisted canonical settings content digest differs");
        }
        ProviderSettingsFile settings = settingsReader.parse(run.settingsJson());
        if (!settingsReader.canonicalJson(settings).equals(run.settingsJson())) {
            throw new IllegalStateException("the persisted settings content is not canonical");
        }
        ProviderSettings section = settings.section(run.provider())
                .orElseThrow(() -> new IllegalStateException("the persisted settings do not configure provider "
                        + run.provider().id()));
        TranslationProvider runtime = providerFactory.create(run.provider(), settings);
        if (!runtime.contract().equals(content.contract())) {
            throw new IllegalStateException("the persisted provider contract differs from the current runtime"
                    + " contract, rule versions or prompt identity");
        }
        String derived = SettingsFingerprint.of(runtime.contract(), section, settings.dispatch());
        if (!derived.equals(run.settingsFingerprint())) {
            throw new IllegalStateException("the persisted settings fingerprint does not match the stored content");
        }
        if (!runtime.settingsFingerprint().equals(run.settingsFingerprint())) {
            throw new IllegalStateException("the runtime provider settings fingerprint differs from the run binding");
        }
    }

    private void verifyPricing(Run run, DispatchPlan plan, ExecutionContextContent content) {
        if (plan.profileJson() == null) {
            if (plan.profileSha256() != null || content.profileFileDigest() != null
                    || content.profileContentDigest() != null) {
                throw new IllegalStateException("the pricing profile binding is incomplete");
            }
        } else {
            verifyPricingContent(plan, content);
        }
        String expectedRunDigest = plan.memoryOnly() || run.provider() == ProviderName.MOCK ? null
                : plan.profileSha256();
        if (!Objects.equals(run.profileDigest(), expectedRunDigest)) {
            throw new IllegalStateException("the run's pricing profile digest does not match the plan binding");
        }
    }

    private void verifyPricingContent(DispatchPlan plan, ExecutionContextContent content) {
        if (plan.profileSha256() == null || !plan.profileSha256().equals(content.profileFileDigest())) {
            throw new IllegalStateException("the persisted pricing profile file digest differs");
        }
        ProfileReader.LoadedProfile profile = profiles.parse(plan.profileJson());
        if (!profile.canonicalJson().equals(plan.profileJson())) {
            throw new IllegalStateException("the persisted canonical pricing profile content is not canonical");
        }
        if (!profile.sha256().equals(content.profileContentDigest())) {
            throw new IllegalStateException("the persisted canonical pricing profile content digest differs");
        }
    }
}
