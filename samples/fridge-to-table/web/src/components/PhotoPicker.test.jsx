import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, fireEvent, render } from '@testing-library/react'

const native = vi.hoisted(() => ({ is: false }))
const camera = vi.hoisted(() => ({ takePhoto: vi.fn() }))
vi.mock('@capacitor/core', () => ({ Capacitor: { isNativePlatform: () => native.is } }))
vi.mock('@capacitor/camera', () => ({ Camera: camera }))

const { default: PhotoPicker } = await import('./PhotoPicker.jsx')

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  camera.takePhoto.mockReset()
  native.is = false
})

describe('PhotoPicker', () => {
  it('is a file input asking for the camera in a browser', () => {
    const onPhoto = vi.fn()
    const { container } = render(<PhotoPicker count={0} max={4} onPhoto={onPhoto} />)
    const input = container.querySelector('input[type=file]')
    const photo = new File(['jpeg'], 'fridge.jpg', { type: 'image/jpeg' })

    fireEvent.change(input, { target: { files: [photo] } })

    expect(input.getAttribute('capture')).toBe('environment')
    expect(onPhoto).toHaveBeenCalledWith(photo)
    expect(camera.takePhoto).not.toHaveBeenCalled()
  })

  it('asks for the first photo, then another, and takes none past the most', () => {
    const label = (count) => {
      const { container } = render(<PhotoPicker count={count} max={4} onPhoto={vi.fn()} />)
      const item = container.querySelector('ion-item.photo-picker')
      const shown = { label: item.textContent, disabled: item.disabled }
      cleanup()
      return shown
    }

    expect(label(0)).toEqual({ label: 'Photograph your fridge', disabled: false })
    expect(label(1)).toEqual({ label: 'Add another photo', disabled: false })
    expect(label(3)).toEqual({ label: 'Add another photo', disabled: false })
    expect(label(4)).toEqual({ label: '4 photos, the most for one meal', disabled: true })
  })

  it('opens the file input from its list item in a browser', () => {
    const click = vi.spyOn(HTMLInputElement.prototype, 'click').mockImplementation(() => {})
    try {
      const { container } = render(<PhotoPicker count={0} max={4} onPhoto={vi.fn()} />)

      fireEvent.click(container.querySelector('ion-item.photo-picker'))

      expect(click).toHaveBeenCalledTimes(1)
      expect(click.mock.contexts[0]).toBe(container.querySelector('input[type=file]'))
      expect(camera.takePhoto).not.toHaveBeenCalled()
    } finally {
      click.mockRestore()
    }
  })

  it("takes the photo with the phone's camera in the Android app, as a JPEG file", async () => {
    native.is = true
    camera.takePhoto.mockResolvedValue({ webPath: 'https://localhost/_capacitor_file_/photo.jpg' })
    const fetch = vi.fn(async () => new Response('jpeg'))
    vi.stubGlobal('fetch', fetch)
    const onPhoto = vi.fn()
    const { container } = render(<PhotoPicker count={0} max={4} onPhoto={onPhoto} />)

    expect(container.querySelector('input[type=file]')).toBeNull()
    await act(async () => fireEvent.click(container.querySelector('ion-item.photo-picker')))

    expect(fetch).toHaveBeenCalledWith('https://localhost/_capacitor_file_/photo.jpg')
    const photo = onPhoto.mock.calls[0][0]
    expect(photo).toBeInstanceOf(File)
    expect(photo.type).toBe('image/jpeg')
    expect(await photo.text()).toBe('jpeg')
  })

  it('says nothing when the camera is backed out of', async () => {
    native.is = true
    camera.takePhoto.mockRejectedValue(new Error('No picture taken.'))
    const onPhoto = vi.fn()
    const { container } = render(<PhotoPicker count={0} max={4} onPhoto={onPhoto} />)

    await act(async () => fireEvent.click(container.querySelector('ion-item.photo-picker')))

    expect(onPhoto).not.toHaveBeenCalled()
    expect(container.querySelector('[role=alert]')).toBeNull()
  })

  it("says why when the camera can't give a photo", async () => {
    native.is = true
    camera.takePhoto.mockRejectedValue(new Error('Camera permission denied'))
    const { container } = render(<PhotoPicker count={0} max={4} onPhoto={vi.fn()} />)

    await act(async () => fireEvent.click(container.querySelector('ion-item.photo-picker')))

    expect(container.querySelector('[role=alert]').textContent).toBe("The camera didn't give a photo: Camera permission denied")
  })
})
