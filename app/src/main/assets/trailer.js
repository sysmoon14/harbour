// Runs in YouTube's player before anything of its own does: see TrailerActivity.kt. Left to choose, it sends AV1, which most TVs have to
// work out the slow way, and enough of it for a screen with twice the dots. Every TV has a chip for H.264.
(() => {
  Object.defineProperty(window, 'devicePixelRatio', { get: () => 1 })
  if (!window.MediaSource) return
  const can = MediaSource.isTypeSupported.bind(MediaSource)
  MediaSource.isTypeSupported = type => !/av01|vp0?[89]/i.test(type) && can(type)
})()
