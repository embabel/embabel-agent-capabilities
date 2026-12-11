/**
 * The photo with a labelled box over each ingredient found. Boxes are fractions of the photo's width and height,
 * so they sit in place at any size the photo is shown.
 */
export default function BoxOverlay({ src, found, alt = 'The fridge photo, with the ingredients found marked' }) {
  return (
    <figure className="marked">
      <img src={src} alt={alt} />
      {found.map(({ label, box }, i) => (
        <div
          key={i}
          className="box"
          data-label={label}
          style={{
            left: percent(box.left),
            top: percent(box.top),
            width: percent(box.right - box.left),
            height: percent(box.bottom - box.top),
          }}
        >
          <span>{label}</span>
        </div>
      ))}
    </figure>
  )
}

const percent = (fraction) => `${(fraction * 100).toFixed(2)}%`
