import { afterEach, describe, expect, it } from 'vitest'
import { cleanup, render } from '@testing-library/react'
import BoxOverlay from './BoxOverlay.jsx'

afterEach(cleanup)

describe('BoxOverlay', () => {
  it('places each box in percent of the photo, so it fits at any size', () => {
    const found = [
      { label: 'egg', box: { left: 0.07, top: 0.617, right: 0.18, bottom: 0.747 } },
      { label: 'lemon', box: { left: 0.653, top: 0.646, right: 0.777, bottom: 0.805 } },
    ]

    const { container } = render(<BoxOverlay src="api/media/photo.jpg" found={found} />)

    const boxes = [...container.querySelectorAll('.box')]
    expect(boxes.map((box) => box.textContent)).toEqual(['egg', 'lemon'])
    const placed = (box) => ['left', 'top', 'width', 'height'].map((side) => `${parseFloat(box.style[side])}%`)
    expect(placed(boxes[0])).toEqual(['7%', '61.7%', '11%', '13%'])
    expect(placed(boxes[1])).toEqual(['65.3%', '64.6%', '12.4%', '15.9%'])
    expect(container.querySelector('img').getAttribute('src')).toBe('api/media/photo.jpg')
  })

  it('shows the photo alone when nothing was found', () => {
    const { container } = render(<BoxOverlay src="api/media/photo.jpg" found={[]} />)

    expect(container.querySelectorAll('.box')).toHaveLength(0)
    expect(container.querySelector('img')).not.toBeNull()
  })
})
