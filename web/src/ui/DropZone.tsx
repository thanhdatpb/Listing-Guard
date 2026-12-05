import { FileTrigger, Button } from 'react-aria-components';

export function DropZone({ label, browse, accept, multiple, onFiles }: {
  label: string; browse: string; accept?: string[]; multiple?: boolean; onFiles: (files: File[]) => void;
}) {
  return <div className="grid justify-items-center gap-3 rounded-lg border border-dashed border-border p-6"
    onDragOver={event => event.preventDefault()}
    onDrop={event => {
      event.preventDefault();
      const files = Array.from(event.dataTransfer.files);
      if (files.length) onFiles(multiple ? files : files.slice(0, 1));
    }}>
    <p>{label}</p>
    <FileTrigger acceptedFileTypes={accept} allowsMultiple={multiple} onSelect={files => {
      if (files?.length) onFiles(Array.from(files));
    }}><Button className="rounded-md border border-border px-3 py-2">{browse}</Button></FileTrigger>
  </div>;
}
