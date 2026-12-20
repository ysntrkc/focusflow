import { Fragment, type ReactNode } from 'react'

const TAG = /<(\w+)>(.*?)<\/\1>/g

/**
 * Renders a translated message whose parts are wrapped in simple, non-nested tags, such as
 * "Press <b>Connect</b>", so word order can differ per language. Unknown tags render as text.
 */
export function rich(message: string, tags: Record<string, (chunk: string) => ReactNode>): ReactNode {
  const nodes: ReactNode[] = []
  let last = 0
  for (const match of message.matchAll(TAG)) {
    const [whole, name, chunk] = match
    const render = tags[name!]
    if (!render) continue
    if (match.index > last) nodes.push(message.slice(last, match.index))
    nodes.push(<Fragment key={nodes.length}>{render(chunk!)}</Fragment>)
    last = match.index + whole.length
  }
  if (last < message.length) nodes.push(message.slice(last))
  return nodes
}
