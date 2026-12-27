for (const node of document.querySelectorAll('.eq')) {
  const formula = node.textContent
  try {
    katex.render(formula, node, {displayMode:node.dataset.d==='true', trust:false,
      throwOnError:true, maxSize:12, maxExpand:500})
  } catch {
    node.textContent = formula
    node.style.textDecoration = 'underline dotted'
  }
}
