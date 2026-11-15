import { Component } from 'react'

/** Catches render errors in a page so one bug doesn't blank the whole app. */
export class ErrorBoundary extends Component {
  state = { error: null }

  static getDerivedStateFromError(error) {
    return { error }
  }

  componentDidCatch(error, info) {
    console.error('Page crashed', error, info.componentStack)
  }

  render() {
    if (!this.state.error) return this.props.children
    return (
      <div className="mx-auto mt-16 max-w-md rounded-xl border border-red-200 bg-white p-6 text-center shadow-sm">
        <h2 className="font-semibold text-zinc-900">Something went wrong on this page</h2>
        <p className="mt-2 text-sm text-zinc-500">{this.state.error.message}</p>
        <button type="button" onClick={() => location.reload()} className="mt-4 rounded-lg bg-zinc-900 px-4 py-2 text-sm font-medium text-white hover:bg-zinc-800">
          Reload
        </button>
      </div>
    )
  }
}
