import type { Metadata } from "next";
import "./globals.css";

export const metadata: Metadata = {
  title: "本地研究助手",
  description: "查询本地资料、研究网页并查看引用来源",
};

export default function RootLayout({ children }: LayoutProps<"/">) {
  return (
    <html
      lang="zh-CN"
      className="h-full antialiased"
    >
      <body className="min-h-full flex flex-col">{children}</body>
    </html>
  );
}
