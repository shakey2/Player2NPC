package com.goodbird.player2npc.client.gui.onboarding;

import com.goodbird.player2npc.companion.onboarding.OnboardingPage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Records the very same Components the page renders, before font wrapping or clipping. */
final class OnboardingNarration implements OnboardingPages.Column {
    private final OnboardingPages.Column column;
    private final List<Component> page = new ArrayList<>();
    private final Map<String, List<Component>> explanations = new HashMap<>();

    OnboardingNarration(int number, OnboardingPages.Column column) {
        this.column = column;
        page.add(OnboardingPages.text("title"));
        page.add(OnboardingPages.text(OnboardingPages.title(number)));
        page.add(OnboardingPages.text("page", number, OnboardingPage.LAST));
    }
    @Override public void text(Component text) { page.add(text); column.text(text); }
    @Override public void heading(Component text) { page.add(text); column.heading(text); }
    @Override public void intro(Component text) { page.add(text); column.intro(text); }
    @Override public void bullet(Component text) { page.add(text); column.bullet(text); }
    @Override public void warning(Component text) { page.add(text); column.warning(text); }
    @Override public void assurance(Component text) { page.add(text); column.assurance(text); }
    @Override public void status(Component text, boolean connected, boolean checking) {
        page.add(text); column.status(text, connected, checking);
    }
    @Override public void gap(int pixels) { column.gap(pixels); }
    @Override public void button(String id, Component title, boolean active, Runnable action) {
        control(id, title);
        column.button(id, title, active, action);
    }
    @Override public void toggle(String id, Component title, boolean on, boolean active, Component unknown, Runnable action) {
        control(id, Component.translatable(OnboardingPages.KEY + "toggle_state", title,
                unknown != null ? unknown : Component.translatable(OnboardingPages.UI + "settings.value." + (on ? "on" : "off"))));
        column.toggle(id, title, on, active, unknown, action);
    }
    /** The page tells the saved number, never the one being typed: a new page text would be read out at every key. */
    @Override public void number(String id, Component title, Component saved, String shown, Component empty,
                                 Consumer<String> typed, Runnable save) {
        control(id, Component.translatable("gui.narrate.editBox", title, saved));
        control(OnboardingPages.saveId(id), Component.translatable(OnboardingPages.UI + "action.save"));
        context(OnboardingPages.saveId(id), title);
        column.number(id, title, saved, shown, empty, typed, save);
    }
    @Override public void live(String id, Component text, boolean problem) {
        context(id, text);
        column.live(id, text, problem);
    }
    @Override public void explanation(String id, Component text) {
        describe(id, text);
        column.text(text);
    }
    void control(String id, Component title) { page.add(title); }
    /** Also used for fixed footer reason lines, which the screen lays out outside the column. */
    void describe(String id, Component text) {
        page.add(text);
        context(id, text);
    }
    @Override public void context(String id, Component... text) {
        explanations.computeIfAbsent(id, ignored -> new ArrayList<>()).addAll(List.of(text));
    }
    Component message() { return CommonComponents.joinForNarration(page.toArray(Component[]::new)); }
    Component explanation(String id) {
        return CommonComponents.joinForNarration(explanations.getOrDefault(id, List.of()).toArray(Component[]::new));
    }
    void narrateExplanation(String id, NarrationElementOutput output) {
        if (!explanations.getOrDefault(id, List.of()).isEmpty()) {
            output.nest().add(NarratedElementType.HINT, explanation(id));
        }
    }
    /** Native Screen narration is scheduled only on a content transition, not on a polling tick. */
    static final class Changes {
        private Component previous;
        boolean update(Component current) {
            boolean changed = !current.equals(previous);
            previous = current.copy();
            return changed;
        }
    }
}
