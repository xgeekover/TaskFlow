import { LanguageSelect } from '@/components/LanguageSwitcher';

import { useAccountLanguage } from './use-account-language';

interface AccountLanguageSwitcherProps {
  /** On the settings page the control has a visible label and an explanation; in the header it is compact. */
  variant?: 'header' | 'settings';
  label?: string;
  description?: string;
}

/** Signed in: switching the language also saves it to the account (FR-323). */
export function AccountLanguageSwitcher({ variant = 'header', label, description }: AccountLanguageSwitcherProps) {
  const { language, change, saving } = useAccountLanguage();

  return (
    <LanguageSelect
      value={language}
      onChange={change}
      disabled={saving}
      label={label}
      visibleLabel={variant === 'settings'}
      description={description}
      size={variant === 'settings' ? 'sm' : 'xs'}
    />
  );
}
