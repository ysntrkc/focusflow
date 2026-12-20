import '@testing-library/jest-dom/vitest'

if (typeof HTMLDialogElement !== 'undefined') {
  if (!HTMLDialogElement.prototype.showModal) {
    HTMLDialogElement.prototype.showModal = function showModal(this: HTMLDialogElement) {
      this.setAttribute('open', '')
      this.dataset.modal = 'true'
      // Like browsers: showModal focuses the first focusable element (often the close button).
      this.querySelector<HTMLElement>('button, input, select, textarea, a[href], [tabindex]')?.focus()
    }
  }
  if (!HTMLDialogElement.prototype.close) {
    HTMLDialogElement.prototype.close = function close(this: HTMLDialogElement) {
      this.removeAttribute('open')
      delete this.dataset.modal
      this.dispatchEvent(new Event('close'))
    }
  }
}
