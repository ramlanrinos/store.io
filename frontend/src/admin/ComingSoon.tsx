// Placeholder for an admin page that arrives in a later task, so its navigation link does not lead nowhere.
export default function ComingSoon({ title }: { title: string }) {
  return (
    <section>
      <h2 className="mb-2 text-lg font-medium">{title}</h2>
      <p>This page is coming soon.</p>
    </section>
  );
}
