# dittoCAD UX standards

The rules every part of dittoCAD's interface follows, whoever builds it and whatever it does. A new tool, panel,
prompt or menu is not finished until it follows every standard here that applies to it; where it cannot, the standard
changes here first, for everything at once. A place that breaks a standard is a bug, not a special case.

Each standard is held by a test that runs it the way a person would (keys, clicks, holds) and checks what they see.
A standard marked **to build** is decided and not yet built everywhere; until it is, it is a gap, listed under
[What is still to build](#what-is-still-to-build).

The principles behind these standards are in [interface-design.md](interface-design.md) (Principles), and every word
a user reads is from [terminology.md](terminology.md). Where this document and those disagree, the owner's newest
words decide, and all three are brought into line.

## 1. Every input is standard

- **Every action is a command.** It has a stable id, a name in [terminology.md](terminology.md)'s words, and keys
  that can be rebound in Settings (Keys). No key is hard-wired into a view. Keys bound in a narrower scope (in a
  sketch) win over the same keys bound everywhere (report 366).
- **No selection-order rituals.** An action that is symmetric takes its inputs in any order. Where roles matter (the
  face that moves, the face it is held to), the roles are shown on the model and can be swapped.
- **Anything can be selected with anything.** Faces, edges, vertices, volumes, construction geometry (planes, lines,
  rays, points), sketch curves and points, and elements can be in one selection together. An action takes what it
  needs from the selection; a selection that holds the inputs of an action offers it. A face and a plane picked
  together offer the line where they meet. Today construction geometry is picked together with faces, edges and
  vertices (Shift and a click, in either order: ConstructionWithPicksTest); rows of the elements panel are picked
  together on their own.
- **Any axis input takes a round thing.** Wherever an action asks for an axis (a revolve, a circular pattern, a
  hinge, a line, a direction), a cylindrical, conical or toroidal face, a circle or arc edge, a hole, or a round sketch
  curve gives its own axis. The axis is linked to what gave it, as every link is (it follows edits and can be
  unlinked), and the action says it inferred it ([§5](#5-inferred-actions-say-what-they-did)): "Axis from cylinder".
  **To build** everywhere an axis is asked.

## 2. Keys: tap, hold and release

A key bound to a tool can be tapped or held, and both mean something. The same holds for a tool's button pressed with
the pointer.

- The construction tools have keys of their own: P plane, L line, R ray, O point (with something to move picked, M
  and R open the move tool with its arrows or its rings; in a sketch, L and R are the sketch's line and rectangle).
- **Tap** (pressed and released before the long-press time, the platform's `longPressTimeoutMillis`, never a
  constant): runs the command. A tool started by a tap is used once and ends: one circle, one plane, one point.
  - The line tool is the exception the user chooses: Settings, "Line tool repeats" (on by default). While it is on, a
    tapped line tool keeps drawing joined lines until Escape, Enter, or another tool.
- **Hold** (still down at the long-press time): the tool's button lights at once, so the hold is seen to be
  recognised. While the key is held:
  - the tool can be used again and again: a circle, then another circle, without pressing anything;
  - releasing the key ends the tool, as a tapped tool ends after its one use.
- **Hold, unused, then release**, on a tool with a hold menu ([§3](#3-hold-menus)): the hold menu opens when the key
  is released. If the tool was used while the key was held, the menu does not open.
- **No sticky input.** Nothing stays in effect after the input that made it has ended, unless the user turned it on
  where they can see it (a setting, a toggle that shows lit). A held key's effect ends with its release; a modifier is
  read while held, never latched; a tool does not stay armed after its key is released; a text field does not keep
  the keyboard after Enter, Escape, or a click anywhere else ([§6](#6-editable-text-in-place)). Every place that takes
  input is held to this by a test (ToolKeysTest for tools' keys).

## 3. Hold menus

A tool that can be done more than one way (a plane: on a face, through three points, offset from a plane, ...) has a
**hold menu** listing each way. Its button carries the hold mark: a small gold mark in its lower right corner. The
hold menu opens by holding the tool's key or its button ([§2](#2-keys-tap-hold-and-release)).

- **Each way is a command of its own**, with its name ("Plane from 3 points"), its icon, and its own rebindable key;
  the palette (Ctrl+Space) lists each one.
- **Filtered by the selection.** With something selected, every way that cannot use the selection is shown disabled,
  in its place: the menu's rows never move or vanish (the layout never shifts).
- **One valid way runs at once.** With something selected, a tap (click or key) on the tool:
  - runs the one way that can use the selection, if there is exactly one, without opening the menu, and says which it
    chose ([§5](#5-inferred-actions-say-what-they-did));
  - opens the filtered menu, if more than one way can use it;
  - starts the tool's own way of placing it on the model, if no way can.
  With nothing selected, a tap starts the tool's own way of placing it on the model.
- **Keys in the menu.** The arrow keys move between rows, Enter runs the lit row, each row's underlined letter runs
  it ([§4](#4-heads-up-questions-answer-by-key)), and Escape closes the menu. A click elsewhere closes it, and the
  click goes on to what it was on.
- **Dismissable as every popup is.** Escape closes the newest popup, hold menu or menu wherever the keyboard is
  (PopupEscapeTest).

The construction tools' ways, as they are named on the menus, each named as "*what* from *what it reads*", in the same
words as the undo list. A menu lists only the ways that are built; those still to build are in italics, and join the
menu when they are.

| Tool | Ways |
|---|---|
| Plane | Plane on face; Plane from 3 points; *Plane offset from plane or face; Plane through line and point; Plane through 2 lines; Plane normal to line at point; Plane midway between 2 faces; Plane tangent to round face; Plane at angle about line* |
| Line, Ray | Line along edge (today only an edge along X, Y or Z); Line through point (along Z); Line where 2 planes meet (construction planes or flat faces, today only where they meet along X, Y or Z); *Line from cylinder (its axis; also from cone, torus, hole); Line from circle (the axis of a circle or arc edge); Line from 2 points; Line normal to face at point* |
| Point | Point at vertex; Point at midpoint (of 2 vertices or a straight edge); Point at centre (of a round face, circle or arc); Point at centroid (of 3 or more vertices, or of faces); *Point where line meets plane; Point where 3 planes meet; Point along edge* |

A ray is a line from its point one way; its menu is the line's, each way named "Ray ...".

## 4. Heads-up questions answer by key

The heads-up place, large at the top of the viewport, shows what an interaction says while it lasts. When the app asks
something there ("Create link?", "Use the face's outline?"), the question must not be missable or slow to answer:

- **It stands out**: the question in the accent colour on a raised surface, its answers as buttons beneath, the
  default answer filled.
- **Every answer has a key: its underlined letter.** Pressing the letter answers, with no modifier, while the
  question shows and no text field has the keyboard; the question's letters win over tool keys for as long as it
  shows. Conventions, so that the same letter means the same thing everywhere:
  - **A**ccept, **Y**es, **A**lways, and an answer named by its action take their first letter (**M**ake joint, **U**se
    outline);
  - **N**o takes N, and Escape too, unless the question also has a Cancel;
  - Cancel takes Escape only, never a letter;
  - Ne**v**er, and any other answer whose first letter is taken, takes the first letter of its label that no other
    answer has;
  - Enter takes the filled default answer.
- **Letters come from the label, not the code.** A label marks its letter (`"&Accept"`, `"Ne&ver"`), and a translation
  marks its own, so the key always matches the word shown in the user's language. A test checks that no two answers of
  a question share a letter, in every language shipped.
- **It does not block.** The model can still be orbited, picked and edited while it shows; an edit, undo or redo that
  makes the question moot drops it.

The same underlined letters mark the rows of hold menus ([§3](#3-hold-menus)) and right-click menus.

## 5. Inferred actions say what they did

Whenever the app chooses an action for the user from what is selected or under the pointer (the one valid way of a
hold menu, an axis taken from a round face, a sketch's plane taken from a face, a link made by a snap, the faces deleted
with one that cannot go alone), it says so:

- the heads-up place **pulses the name of the action it chose**, in the same words as its menu row and its undo step:
  "Line from cylinder", "Line from circle", "Plane from 3 points";
- it shows at full strength long enough to read at a glance (1.5 s, plus 40 ms for each character past 20), then fades
  over 0.3 s; a newer one replaces it at once; it never blocks a click;
- it shows only what was inferred: an action the user chose by name (a menu row, the palette) is not announced.

Held by HoldToolsTest.

## 6. Editable text in place

Names shown on the model or in the heads-up place (a selection group's name, a size's expression) are edited where
they are shown, never in a dialog.

- The text shows with a small pencil beside it; a click on either starts editing, with the whole text selected so
  typing replaces it (LeadingValueTest).
- Enter, Tab, or a click anywhere else takes what was typed; Escape puts it back (ValueKeysTest, RenameTest).
- After either, the keyboard goes back to the viewport at once: the field is not left holding keys
  ([§2](#2-keys-tap-hold-and-release), no sticky input).
- The user is never prompted to name something: a name is offered for editing, never asked for.

## 7. Selection groups

A **selection group** keeps a selection to pick again later, as an RTS game keeps groups of units. There are nine, by
number, kept for each part while the document is open (keeping them in the saved document is still to build).

- **Ctrl+1 to Ctrl+9** sets the group to what is selected now. Setting a group that has a name keeps the name.
  Setting it with nothing selected empties it, and its name goes with it.
- **1 to 9** selects the group, replacing the selection. **Shift+1 to Shift+9** adds it to the selection, where the
  two can be picked together (faces, edges and vertices together; volumes and elements together). Pressing the number
  of the group that is selected already frames the view on it. A number whose group holds nothing does nothing.
- A group holds its picks by reference, as the selection does: they follow edits, and a pick whose face or element is
  gone drops out of the group; a group left with nothing goes.
- While a group is selected, its name shows in the heads-up place as editable text with a pencil
  ([§6](#6-editable-text-in-place)): "Group 3" until it is renamed. Picking anything else ends it. A blank name gives
  back "Group 3". The user is never asked to name a group.
- The keys are rebindable commands ("Select group 1", "Set group 1", "Add group 1", ...). They act outside a sketch
  and where no text field has the keyboard, so typing a number in a field or a sketch never picks a group.
- The standard views are on the number pad: Num 1 front (Ctrl+Num 1 back), Num 3 right (Ctrl+Num 3 left), Num 7 top
  (Ctrl+Num 7 bottom), Num 0 isometric.

Held by SelectionGroupTest.

## 8. Confirm, cancel, back out

- **Enter** confirms: a field's value, a tool's input typed in the heads-up place, a question's default answer, the lit
  row of a menu (ValueKeysTest).
- **Escape** undoes the innermost thing in progress, one per press, never two (StandardKeysTest, PopupEscapeTest):
  1. the newest popup, hold menu or right-click menu closes;
  2. a field's typing is put back;
  3. a heads-up question is answered No (or Cancel, where it has one);
  4. a tool in use stops, leaving what it already made;
  5. the selection clears;
  6. isolation stops;
  7. the edit context is left, one level.
- **Leaving a field** for anywhere else confirms it, as Enter does (RenameTest).
- **Ctrl+Z** and **Ctrl+Y** undo and redo, one step per user action, each step named in the undo list by the same
  words as the action ([§5](#5-inferred-actions-say-what-they-did)).
- **Delete** deletes what is selected as one step; a single face of a feature that acts on faces (a fillet's face) is
  taken out of that feature, not the whole feature deleted (report 364).
  A face of a solid read from a file that cannot go alone (one wall of a pocket, a boss's cap, half a hole) is deleted
  with the pocket, hole or boss it is part of, as one step, and the heads-up place pulses "Delete N faces together"
  ([§5](#5-inferred-actions-say-what-they-did)); where nothing can go with it, nothing changes and the heads-up place
  says why (ImportedSolidTest).

## 9. Starting a sketch on a face

A sketch started on a flat face lies on it and is linked to it. As it opens, the heads-up place asks
"Use the face's outline?" ([§4](#4-heads-up-questions-answer-by-key)): **U**se outline, **N**o (and Escape). Use
outline adds a curve along each edge of the face, linked to the model. There is no separate button or key for it.

The curves an outline adds are curves like any other: the region they bound can be picked, extruded and cut, and each
curve can be picked, constrained, trimmed and unlinked (OutlineQuestionTest). The question shows until it is answered
or the sketch has a curve drawn in it.

The inside of every closed loop is a region to pick, a loop drawn inside the outline included, however many loops lie
round it: a circle inside the outline is picked and extruded alone. With nothing picked, the sketch swept whole leaves
a loop's inside as a hole, as it always has: a plate with a hole (RegionsTest, NestedRegionsTest, OutlineRegionsTest).

## 10. The other standard behaviours

Already built, each held by its test:

- a new thing opens with its value or name selected, so typing replaces it: LeadingValueTest, ElementOrderTest;
- F2 renames what is selected, Enter opens it, Delete deletes it: StandardKeysTest;
- a double click opens what has an edit context, one level at a time: ClimbingTest;
- the right button's menu is the item's under the pointer, and on empty space the view's: ContextMenuTest;
- a long press on the model opens the hold menu of everything pickable under the pointer, nearest first:
  WindowContentTest (report 286);
- Ctrl+C and Ctrl+V copy and paste: CopyPiecesTest;
- Ctrl+A selects everything in the edit context: SelectAllTest;
- Ctrl+D duplicates what is selected: DuplicateTest;
- the arrow keys step through the elements panel's rows: RowStepsTest;
- Tab and Shift+Tab move between the inspector's fields, taking what was typed: TabFieldsTest;
- the mouse's back and forward buttons and Alt+Left/Alt+Right step through recent selections.

## 11. Checklist for anything new

Before a change that adds or alters interaction lands, it is checked against this list, and each line that applies
has a test:

1. Its action is a command with a rebindable key, in the palette, named in terminology.md's words.
2. It reads a mixed selection in any order, and takes a round thing's axis where it wants an axis.
3. Tap and hold do what [§2](#2-keys-tap-hold-and-release) says; nothing it does is sticky.
4. If it can be done several ways, it has a hold menu with each way a command, filtered by the selection, running the
   only valid way at once.
5. Anything it infers is pulsed by name in the heads-up place.
6. Any question it asks is in the heads-up place, answered by underlined letters, Escape and Enter.
7. Escape backs out of it one step at a time, and it is one named undo step.
8. Its text is from labels that can be translated, with their letters marked in the label.
9. The layout does not move when it appears, is disabled, or goes.

## What is still to build

In the order they are built, each landing as its own push:

1. A round thing's axis wherever an axis is asked (§1), with a line along any direction, not only X, Y or Z, which
   lines from cylinders, circles and two planes slanted to the axes need.
2. Selection groups kept in the saved document (§7).
