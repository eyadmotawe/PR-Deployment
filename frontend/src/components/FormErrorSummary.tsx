import { useEffect, useId, useRef } from "react";

interface FormErrorSummaryProps {
  formError: string | null;
  fieldErrors: Record<string, string>;
  fieldLabels?: Record<string, string>;
  focusKey: number;
}

export function FormErrorSummary({
  formError,
  fieldErrors,
  fieldLabels = {},
  focusKey,
}: FormErrorSummaryProps) {
  const titleId = useId();
  const summaryRef = useRef<HTMLDivElement>(null);
  const entries = Object.entries(fieldErrors);
  const hasErrors = Boolean(formError) || entries.length > 0;

  useEffect(() => {
    if (hasErrors && focusKey > 0) {
      summaryRef.current?.focus();
    }
  }, [hasErrors, focusKey]);

  if (!hasErrors) {
    return null;
  }

  return (
    <div
      ref={summaryRef}
      role="alert"
      tabIndex={-1}
      className="error-summary"
      aria-labelledby={titleId}
    >
      <h3 id={titleId}>There is a problem</h3>
      {formError ? <p>{formError}</p> : null}
      {entries.length > 0 ? (
        <ul>
          {entries.map(([field, message]) => (
            <li key={field}>
              <a href={`#field-${field}`}>
                {fieldLabels[field] ?? field}: {message}
              </a>
            </li>
          ))}
        </ul>
      ) : null}
    </div>
  );
}
