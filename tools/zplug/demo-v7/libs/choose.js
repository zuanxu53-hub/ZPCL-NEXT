// Any number of choices. Resolve only after the current dialog is removed.
function choose(title, description, labels) {
  return new Promise(resolve => {
    const dialog = document.createElement('dialog')
    const heading = document.createElement('h1')
    heading.textContent = title
    const text = document.createElement('p')
    text.textContent = description
    const footer = document.createElement('footer')
    for (const label of labels) {
      const button = document.createElement('button')
      button.textContent = label
      button.onclick = () => dialog.close(label)
      footer.append(button)
    }
    dialog.append(heading, text, footer)
    dialog.addEventListener('close', () => {
      dialog.remove()
      resolve(dialog.returnValue || null)
    }, {once:true})
    document.body.append(dialog)
    dialog.showModal()
  })
}
