declare class PayGrid {
  constructor(options: { key: string; paymentSessionId: string; checkoutUrl?: string; onResult?: (r: unknown) => void; onClose?: () => void });
  open(): { close(): void };
}
