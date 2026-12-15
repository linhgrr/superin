/** A React ref for fixed controls whose labels can wrap under text enlargement. */
export function reserveHeight(property: "--tabs-space" | "--accessory-space") {
  return (element: HTMLElement | null) => {
    if (!element) return;
    const style = document.documentElement.style;
    const measure = () => {
      if (element.offsetHeight) style.setProperty(property, element.offsetHeight + "px");
    };
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(element);
    return () => {
      observer.disconnect();
      style.removeProperty(property);
    };
  };
}
