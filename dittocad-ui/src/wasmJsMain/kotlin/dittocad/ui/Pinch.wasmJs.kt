@file:OptIn(ExperimentalWasmJsInterop::class)

package dittocad.ui

import androidx.compose.ui.input.pointer.PointerEvent

internal actual fun PointerEvent.pinched(): Float = lastPinch

// What the wheel event Compose is handling pinches by: the page's listener hears each one before Compose does.
private var lastPinch = 0f

/**
 * Hands the page's pinches of a touchpad to the interface, and keeps the browser from zooming the page by them or by the
 * wheel turned with Ctrl held, wherever the pointer is; Ctrl with plus, minus and 0 stay the browser's. Called once, as
 * the page loads.
 */
fun takePinches() {
    hearWheel { deltaY, ctrl, ctrlHeld -> lastPinch = PinchEvents.pinched(deltaY, ctrl, ctrlHeld) }
    hearGestures(PinchEvents::deltaOf)
}

@JsFun(
    """(heard) => {
        let held = false;
        const keys = (e) => { held = e.ctrlKey; };
        for (const type of ['keydown', 'keyup', 'pointermove', 'pointerdown']) window.addEventListener(type, keys, { capture: true, passive: true });
        window.addEventListener('wheel', (e) => {
            if (e.ctrlKey) e.preventDefault();
            heard(e.deltaY, e.ctrlKey, held);
        }, { capture: true, passive: false });
    }""",
)
private external fun hearWheel(heard: (Double, Boolean, Boolean) -> Unit)

// Safari tells of a touchpad's pinch by gesture events of its own; each goes on as the wheel event other browsers send.
// On a touch screen they come beside the fingers' own events, and are left alone.
@JsFun(
    """(deltaOf) => {
        if (navigator.maxTouchPoints > 0) return;
        let scale = 1;
        window.addEventListener('gesturestart', (e) => { e.preventDefault(); scale = e.scale; }, { capture: true, passive: false });
        window.addEventListener('gestureend', (e) => e.preventDefault(), { capture: true, passive: false });
        window.addEventListener('gesturechange', (e) => {
            e.preventDefault();
            const deltaY = deltaOf(e.scale / scale);
            scale = e.scale;
            e.composedPath()[0].dispatchEvent(new WheelEvent('wheel', {
                deltaY, ctrlKey: true, clientX: e.clientX, clientY: e.clientY, bubbles: true, composed: true, cancelable: true,
            }));
        }, { capture: true, passive: false });
    }""",
)
private external fun hearGestures(deltaOf: (Double) -> Double)
