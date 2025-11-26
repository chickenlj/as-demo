/*
 * Copyright 2025 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

import React, { createContext, useContext, useState, ReactNode } from 'react';
import { BrowserSession } from '../_types/browserModel';

interface BrowserDetailState {
  browserData: any | null;
  sessions: BrowserSession[];
  selectedSession: BrowserSession | null;
}

interface BrowserDetailContextType {
  state: BrowserDetailState;
  setState: React.Dispatch<React.SetStateAction<BrowserDetailState>>;
}

const BrowserDetailContext = createContext<BrowserDetailContextType | undefined>(undefined);

export const BrowserDetailProvider: React.FC<{ children: ReactNode }> = ({ children }) => {
  const [state, setState] = useState<BrowserDetailState>({
    browserData: null,
    sessions: [],
    selectedSession: null,
  });

  return (
    <BrowserDetailContext.Provider value={{ state, setState }}>
      {children}
    </BrowserDetailContext.Provider>
  );
};

export const useBrowserDetailContext = () => {
  const context = useContext(BrowserDetailContext);
  if (context === undefined) {
    throw new Error('useBrowserDetailContext must be used within a BrowserDetailProvider');
  }
  return context;
};

