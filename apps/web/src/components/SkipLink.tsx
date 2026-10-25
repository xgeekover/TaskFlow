import { useTranslation } from 'react-i18next';

interface SkipLinkProps {
  /** Id of the focusable (`tabIndex={-1}`) main region. */
  targetId: string;
}

/** First focusable element of a layout; visible only while focused (styles in `app/global.css`). */
export function SkipLink({ targetId }: SkipLinkProps) {
  const { t } = useTranslation();

  return (
    <a
      className="skip-link"
      href={`#${targetId}`}
      onClick={(event) => {
        const target = document.getElementById(targetId);
        if (target) {
          // Move focus without changing the URL hash (the router owns the URL).
          event.preventDefault();
          target.focus();
        }
      }}
    >
      {t('skipToContent')}
    </a>
  );
}
