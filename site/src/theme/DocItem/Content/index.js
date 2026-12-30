import Content from '@theme-original/DocItem/Content';
import Admonition from '@theme/Admonition';
import { HtmlClassNameProvider } from '@docusaurus/theme-common';
import { useDoc } from '@docusaurus/plugin-content-docs/client';

/**
 * A page this language has no text of its own for is shown in English
 * (scripts/collect.mjs): the reader is told so in their language, and the text
 * reads left to right, also on the Persian site, which is laid out the other way.
 */
export default function DocItemContent(props) {
  const { only_english: told } = useDoc().frontMatter;
  if (!told) return <Content {...props} />;
  return (
    <HtmlClassNameProvider className="gl-english-page">
      <Admonition type="note">{told}</Admonition>
      <div lang="en" dir="ltr"><Content {...props} /></div>
    </HtmlClassNameProvider>
  );
}
