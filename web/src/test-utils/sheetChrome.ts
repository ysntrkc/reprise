/** One element's opening tag, without the `useId` values that differ between renders. */
function tag(element: Element | null | undefined) {
  if (element == null) return null
  const attributes = [...element.attributes].filter(({ name }) => name !== 'id' && name !== 'aria-labelledby')
  return [element.tagName.toLowerCase(), ...attributes.map(({ name, value }) => `${name}="${value}"`)].join(' ')
}

/**
 * The chrome a sheet draws around its content — backdrop, panel, grab handle, scrolling body,
 * header and footer — as exact markup, so a refactor of that chrome can be compared before and after.
 */
export function sheetChrome(dialog: HTMLElement) {
  const backdrop = dialog.parentElement
  const [handle, body, ...after] = [...dialog.children]
  const header = body?.firstElementChild
  const labelledBy = dialog.getAttribute('aria-labelledby')
  return {
    portalled: backdrop?.parentElement === document.body,
    backdrop: tag(backdrop),
    panel: tag(dialog),
    labelledBy: labelledBy == null ? null : tag(document.getElementById(labelledBy)),
    handle: handle?.outerHTML,
    body: tag(body),
    header: tag(header),
    headerChildren: [...(header?.children ?? [])].map(tag),
    after: after.map(tag),
  }
}
