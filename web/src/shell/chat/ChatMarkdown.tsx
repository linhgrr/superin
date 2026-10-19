import Markdown, { type Components } from "react-markdown";
import remarkGfm from "remark-gfm";

/**
 * ChatMarkdown.kt's chat tuning: one real heading level then bold body, links that are
 * identifiably links (tint, bold, underline), inline code as a quiet outlined chip a size under the
 * body, fences and tables that scroll sideways rather than wrap, GFM (tables, strikethrough,
 * autolinks) as the Android renderer parses it. The bubble owns the text colour.
 */
const COMPONENTS: Components = {
  h1: ({ children }) => <h1 className="text-title-large font-bold">{children}</h1>,
  // remark-gfm's footnote section labels itself with an h2 of class sr-only; that one stays hidden.
  h2: ({ className, children }) => <h2 className={className === "sr-only" ? "sr-only" : "text-title-medium font-bold"}>{children}</h2>,
  h3: ({ children }) => <h3 className="font-bold">{children}</h3>,
  h4: ({ children }) => <h4 className="font-bold">{children}</h4>,
  h5: ({ children }) => <h5 className="font-bold">{children}</h5>,
  h6: ({ children }) => <h6 className="font-bold">{children}</h6>,
  // Only a link that leaves for somewhere real; a footnote's #anchor or a URL the default transform
  // emptied as unsafe reads as its text.
  a: ({ href, children }) =>
    href && /^(https?|mailto):/i.test(href) ? (
      <a href={href} target="_blank" rel="noopener noreferrer" className="font-bold text-tint underline">
        {children}
      </a>
    ) : (
      <>{children}</>
    ),
  // The CSP blocks remote images, so an image is its alt text.
  img: ({ alt }) => <>{alt}</>,
  ul: ({ children }) => <ul className="list-disc pl-5">{children}</ul>,
  ol: ({ children }) => <ol className="list-decimal pl-5">{children}</ol>,
  blockquote: ({ children }) => <blockquote className="border-l-2 border-hairline pl-3">{children}</blockquote>,
  hr: () => <hr className="border-hairline" />,
  code: ({ children }) => (
    <code className="rounded-[6px] border border-hairline bg-gray-fill px-1 font-mono text-body-medium">{children}</code>
  ),
  // A table too wide for the bubble scrolls sideways rather than clipping (ChatMarkdown.kt's dimens):
  // 8px cell padding, hairline rules, a faint fill, the header bold.
  table: ({ children }) => (
    <div className="overflow-x-auto">
      <table className="border-collapse bg-gray-fill/40 text-body-medium">{children}</table>
    </div>
  ),
  th: ({ children, style }) => <th style={style} className="border border-hairline p-2 text-left font-bold">{children}</th>,
  td: ({ children, style }) => <td style={style} className="border border-hairline p-2 align-top">{children}</td>,
  // A fence's code is not a chip: the panel is the pre.
  pre: ({ children }) => (
    <pre className="overflow-x-auto rounded-xs bg-gray-fill p-2 text-body-medium [&>code]:border-0 [&>code]:bg-transparent [&>code]:p-0">
      {children}
    </pre>
  ),
};

const PLUGINS = [remarkGfm];

/** One assistant reply, already trimmed and non-empty. Blocks sit 4px apart (Spacing.xs). */
export function ChatMarkdown({ content }: { content: string }) {
  return (
    <div className="flex flex-col gap-1 text-body-large break-words">
      <Markdown remarkPlugins={PLUGINS} components={COMPONENTS}>{content}</Markdown>
    </div>
  );
}
