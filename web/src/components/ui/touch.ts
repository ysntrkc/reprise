/**
 * The touch floor, as one name.
 *
 * Spec §5 rule 1 puts every interactive element at `--reprise-touch-min` (44px), and §2.6 makes
 * that a token precisely so a test can assert against it. This constant is the join: primitives
 * apply it, their tests assert it, and `index.css.test.ts` asserts the utility maps to the token.
 * Asserting the class directly in a component test would couple that test to a Tailwind name; via
 * this constant, renaming the utility is a one-line change that no test has to follow.
 *
 * The floor is two-dimensional: `min-h-touch` alone leaves a short-label control (a `↑`/`↓` glyph
 * button, an icon button) ~35px wide and under the 44px target the rule mandates for *every*
 * interactive element. `min-w-touch` generates from the same `--spacing-touch` token, so pairing
 * the two here fixes every call site at once. A control that is already wider than the floor (a
 * `flex-1` nav tab, a full-width button, a text input) is unaffected by a *minimum* width.
 */
export const TOUCH_MIN_CLASS = 'min-h-touch min-w-touch'
