import { afterEach, describe, expect, it } from 'vitest'
import { cleanup, render } from '@testing-library/react'
import StepList, { STEPS } from './StepList.jsx'

afterEach(cleanup)

const item = (container, step) => container.querySelector(`[data-step="${step}"]`)

describe('StepList', () => {
  it('shows all six steps, in order, waiting until told otherwise', () => {
    const { container } = render(<StepList steps={{}} />)

    const shown = [...container.querySelectorAll('[data-step]')]
    expect(shown.map((each) => each.dataset.step)).toEqual(STEPS.map((each) => each.step))
    expect(shown.every((each) => each.dataset.state === 'waiting')).toBe(true)
  })

  it('lists the picture last, as it is drawn after the recipe is read aloud', () => {
    expect(STEPS.map((each) => each.step).slice(-2)).toEqual(['readAloud', 'drawDish'])
  })

  it('names the model a step will use, and once done, what it did', () => {
    const { container } = render(
      <StepList
        steps={{
          findIngredients: { step: 'findIngredients', state: 'done', model: 'qwen3-vl-4b, on the agent\'s own GPU', note: 'Ingredients found by qwen3-vl-4b, on the agent\'s own GPU' },
          drawDish: { step: 'drawDish', state: 'running', model: 'flux2-klein, on the agent\'s own GPU' },
          readAloud: { step: 'readAloud', state: 'waiting', model: 'kokoro, on the agent\'s own GPU' },
        }}
      />,
    )

    expect(item(container, 'findIngredients').textContent).toContain('Ingredients found by qwen3-vl-4b, on the agent\'s own GPU')
    expect(item(container, 'drawDish').textContent).toContain('Image generation: flux2-klein, on the agent\'s own GPU')
    expect(item(container, 'drawDish').dataset.state).toBe('running')
    expect(item(container, 'readAloud').textContent).toContain('Speech: kokoro, on the agent\'s own GPU')
  })

  it('says why a step could not run, and that a typed request needed no transcription', () => {
    const { container } = render(
      <StepList
        steps={{
          transcribeRequest: { step: 'transcribeRequest', state: 'skipped', model: 'whisper-base.en', note: 'Typed, so there was nothing to write down' },
          drawDish: { step: 'drawDish', state: 'unavailable', model: 'flux2-klein', note: 'No picture: flux2-klein can’t run now (model_not_loaded)' },
        }}
      />,
    )

    expect(item(container, 'transcribeRequest').dataset.state).toBe('skipped')
    expect(item(container, 'drawDish').dataset.state).toBe('unavailable')
    expect(item(container, 'drawDish').textContent).toContain('No picture: flux2-klein')
  })
})
