// Ported verbatim from packages/utils/src/internals/general.ts (expandShadowRoots).
// Traverses DOM and expands shadow-root elements (created by custom components).
function expandShadowRoots(document) {
    // The copy lives in an inert document, so the page is left as it is and nothing in the copy runs or loads.
    const copy = document.implementation.createHTMLDocument('');
    const root = copy.importNode(document.documentElement, true);

    // Appends the content of every open shadow root to the copy of its host.
    function expand(original, clone) {
        for (let index = 0; index < original.children.length; index++) {
            expand(original.children[index], clone.children[index]);
        }

        for (const node of original.shadowRoot?.childNodes ?? []) {
            const imported = clone.appendChild(copy.importNode(node, true));

            if (node.nodeType === Node.ELEMENT_NODE) {
                expand(node, imported);
            }
        }
    }

    expand(document.documentElement, root);

    return root.outerHTML;
}
