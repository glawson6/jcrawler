// Ported verbatim from packages/utils/src/internals/general.ts (snapshotPageWithIframes).
// Serializes the page and collects its `iframe` elements. Runs in the browser, in a single call, so the HTML
// and the elements describe the same state of the page. In the HTML, every collected iframe carries its index
// in the `data-crawlee-iframe-id` attribute.
function snapshotPageWithIframes(document, serialize) {
    const attribute = 'data-crawlee-iframe-id';
    const iframes = [];

    // Shadow roots are only searched when their content gets into the snapshot.
    function collect(root) {
        for (const element of root.querySelectorAll(serialize ? '*' : 'iframe')) {
            if (element.localName === 'iframe') {
                iframes.push(element);
            }

            if (element.shadowRoot) {
                collect(element.shadowRoot);
            }
        }
    }

    collect(document);
    iframes.forEach((iframe, index) => iframe.setAttribute(attribute, String(index)));

    let html;
    if (serialize) {
        html = serialize(document);
    } else {
        // Same output as `page.content()`.
        const doctype = document.doctype ? new XMLSerializer().serializeToString(document.doctype) : '';
        html = doctype + document.documentElement.outerHTML;
    }

    iframes.forEach((iframe) => iframe.removeAttribute(attribute));

    return { html, iframes };
}
