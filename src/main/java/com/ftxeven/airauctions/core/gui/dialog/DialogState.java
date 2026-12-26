package com.ftxeven.airauctions.core.gui.dialog;

import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

// what a session shown as a dialog has on the viewer's screen: the dialog the client was last sent, what its inputs
// hold, and whether a click on it is being answered
public final class DialogState {

    private record Showing(ResolvedDialog dialog,
                           long generation
    ) {
    }

    private volatile @Nullable Showing current;
    private volatile Map<String, String> values = Map.of();
    private final AtomicBoolean answering = new AtomicBoolean();

    public void show(ResolvedDialog dialog,
                     long generation) {
        this.current = new Showing(dialog, generation);
        this.values = dialog.values();
    }

    // whether a dialog is on the viewer's screen
    public boolean visible() {
        return current != null;
    }

    // The dialog is off the viewer's screen: closed by the server, or taken away for a prompt. What the inputs held
    // is kept, so that the dialog can come back with it
    public void hide() {
        this.current = null;
    }

    // the number of the showing on screen, 0 when there is none
    public long generation() {
        Showing showing = current;

        return showing != null ? showing.generation() : 0;
    }

    // The dialog on screen if it is the showing numbered 'generation': null for a click from one that has been replaced
    public @Nullable ResolvedDialog showing(long generation) {
        Showing showing = current;

        return showing != null && showing.generation() == generation ? showing.dialog() : null;
    }

    public boolean shows(long generation) {
        return showing(generation) != null;
    }

    // what the player's dialog holds in each input, as far as the server knows: what it was shown with, or what the
    // last click submitted
    public Map<String, String> values() {
        return values;
    }

    public void values(Map<String, String> values) {
        this.values = Map.copyOf(values);
    }

    // True from the moment a button click is accepted until it is concluded. False when an earlier click is still
    // being answered.
    public boolean beginAnswer() {
        return answering.compareAndSet(false, true);
    }

    public void endAnswer() {
        answering.set(false);
    }

    public boolean answering() {
        return answering.get();
    }
}