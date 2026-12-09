import { QueryClient, useQuery } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import QueryScope from './QueryScope'

/** Caches under a key that carries no user id — exactly the keys the Stats screen uses. */
function Owner({ fetchName }: { readonly fetchName: () => Promise<string> }) {
  const query = useQuery({ queryKey: ['owner'], queryFn: fetchName })
  return <p>{query.data ?? 'loading'}</p>
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe('QueryScope', () => {
  it('should_neverShowTheFirstUsersData_when_theUserChanges', async () => {
    // given: user A's name is cached
    const { rerender } = render(
      <QueryScope userId="user-a">
        <Owner fetchName={() => Promise.resolve('Alice')} />
      </QueryScope>,
    )
    expect(await screen.findByText('Alice')).toBeInTheDocument()

    // when: the signed-in user becomes B, whose fetch has not answered yet
    let answerB: (name: string) => void = () => undefined
    const pendingB = new Promise<string>((resolve) => {
      answerB = resolve
    })
    rerender(
      <QueryScope userId="user-b">
        <Owner fetchName={() => pendingB} />
      </QueryScope>,
    )

    // then: nothing of A's renders while B loads. One shared client would show 'Alice' here, from
    // cache, for exactly the render before B's fetch lands.
    expect(screen.queryByText('Alice')).not.toBeInTheDocument()
    expect(screen.getByText('loading')).toBeInTheDocument()
    answerB('Bob')
    expect(await screen.findByText('Bob')).toBeInTheDocument()
  })

  it('should_clearTheReplacedClient_when_theUserSignsOut', async () => {
    // given
    const clear = vi.spyOn(QueryClient.prototype, 'clear')
    const { rerender } = render(
      <QueryScope userId="user-a">
        <Owner fetchName={() => Promise.resolve('Alice')} />
      </QueryScope>,
    )
    await screen.findByText('Alice')

    // when
    rerender(
      <QueryScope userId={null}>
        <p>signed out</p>
      </QueryScope>,
    )

    // then: A's cache is emptied, not merely unreachable
    expect(clear).toHaveBeenCalledTimes(1)
  })

  it('should_keepTheSameClient_when_theUserIsUnchanged', async () => {
    // given
    const fetchName = vi.fn(() => Promise.resolve('Alice'))
    const { rerender } = render(
      <QueryScope userId="user-a">
        <Owner fetchName={fetchName} />
      </QueryScope>,
    )
    await screen.findByText('Alice')

    // when
    rerender(
      <QueryScope userId="user-a">
        <Owner fetchName={fetchName} />
      </QueryScope>,
    )

    // then: no remount, no refetch
    expect(screen.getByText('Alice')).toBeInTheDocument()
    expect(fetchName).toHaveBeenCalledTimes(1)
  })
})
