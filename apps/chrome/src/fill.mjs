export function fillCode(code) {
  let node = document.activeElement;
  while (node?.shadowRoot?.activeElement) node = node.shadowRoot.activeElement;
  if (!(node instanceof HTMLInputElement || node instanceof HTMLTextAreaElement) || node.disabled || node.readOnly) return false;
  const write = (target, value) => {
    const prototype = target instanceof HTMLTextAreaElement ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
    Object.getOwnPropertyDescriptor(prototype, 'value').set.call(target, value);
    target.dispatchEvent(new InputEvent('input', { bubbles: true, data: value, inputType: 'insertText' }));
    target.dispatchEvent(new Event('change', { bubbles: true }));
  };
  if (node.maxLength !== 1) { write(node, code); return true; }
  const boxes = [...(node.form ?? node.getRootNode()).querySelectorAll('input')].filter((item) => item.maxLength === 1 && !item.disabled && !item.readOnly && item.type !== 'hidden');
  const start = boxes.indexOf(node);
  [...code].forEach((digit, index) => { const box = boxes[start + index]; if (box) { box.focus(); write(box, digit); } });
  return true;
}
